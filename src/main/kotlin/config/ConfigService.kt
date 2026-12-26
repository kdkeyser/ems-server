package io.konektis.config

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The runtime source of truth for the effective device/settings config, bridging the yaml file and
 * the database.
 *
 * Boot ([resolve]) picks the source and, in [ConfigSource.database] mode, seeds the DB from the yaml
 * file on first use. [update] validates and persists a new config (database mode only) and publishes
 * it on [configFlow].
 */
class ConfigService(
    private val fileConfig: Config,
    private val store: ConfigStore,
    private val json: Json = DEFAULT_JSON,
) {
    val source: ConfigSource get() = fileConfig.configSource

    private val _configFlow = MutableStateFlow(fileConfig)
    val configFlow: StateFlow<Config> = _configFlow.asStateFlow()

    @Volatile
    var version: Int = 0
        private set

    fun current(): Config = _configFlow.value

    /**
     * Resolve and publish the effective config for this boot:
     * - [ConfigSource.file]: the yaml config, unchanged.
     * - [ConfigSource.database]: the stored document (seeded from the yaml config on first use), with
     *   bootstrap fields always taken from the file ([Config.withBootstrapFrom]).
     */
    fun resolve(): Config {
        val resolved = when (source) {
            ConfigSource.file -> fileConfig
            ConfigSource.database -> resolveFromDatabase()
        }
        _configFlow.value = resolved
        return resolved
    }

    private fun resolveFromDatabase(): Config {
        val stored = store.load()
        return if (stored == null) {
            // First use in database mode: seed the DB from the current yaml config so the operator
            // starts from their existing setup rather than an empty config.
            version = store.save(json.encodeToString(fileConfig))
            fileConfig
        } else {
            version = stored.version
            json.decodeFromString<Config>(stored.json).withBootstrapFrom(fileConfig)
        }
    }

    /**
     * Validate and persist a changed config, returning the new effective config. [change] gets the
     * current config; changes run one at a time, so two admins saving at once don't undo each other.
     * Bootstrap fields in the result are ignored (always taken from the file).
     *
     * @param basedOn the [version] the change was made on, or null to skip that check.
     * @throws ConfigChangedException if someone saved another version since.
     * @throws ConfigReadOnlyException in [ConfigSource.file] mode (the file is the source of truth).
     * @throws ConfigValidationException if the result is invalid.
     */
    @Synchronized
    fun update(basedOn: Int? = null, change: (Config) -> Config): Config {
        if (source == ConfigSource.file) throw ConfigReadOnlyException()
        if (basedOn != null && basedOn != version) throw ConfigChangedException()
        val effective = change(current()).withBootstrapFrom(fileConfig)
        effective.validate().orThrow()
        version = store.save(json.encodeToString(effective))
        _configFlow.value = effective
        return effective
    }

    /** The config with its own version, never one with the other's. */
    @Synchronized
    fun versioned(): Pair<Int, Config> = version to current()

    /** Replaces the whole config. */
    fun update(candidate: Config): Config = update { candidate }

    companion object {
        val DEFAULT_JSON = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    }
}

/** Thrown when a change was made on a config that someone else has changed since. */
class ConfigChangedException : Exception("The config was changed since it was read")

/** Thrown when a config write is attempted while the file is the source of truth (`configSource: file`). */
class ConfigReadOnlyException :
    Exception("Config is file-sourced (configSource: file) and read-only; set configSource: database to edit at runtime")
