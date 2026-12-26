package io.konektis.users

import io.klogging.logger
import io.konektis.config.WebSocketConfig
import io.konektis.config.fatalLoginErrors
import io.konektis.config.loginWarnings

const val RESET_PASSWORD_COMMAND = "reset-password"

private val logger = logger("io.konektis.users.AccountSetup")

/**
 * Creates the first admin from the config file's login when there are no accounts yet; after that the
 * database is authoritative and the config login is ignored.
 *
 * Returns the reasons not to start. Only a [deployed] server is refused: local runs use the bundled
 * config, which ships the development login on purpose.
 */
suspend fun prepareAccounts(users: UserService, login: WebSocketConfig, deployed: Boolean): List<String> {
    if (!users.isEmpty()) {
        logger.info("Accounts come from the database; websocket.username/password in config.yaml are ignored")
        return emptyList()
    }
    if (deployed) login.fatalLoginErrors().let { if (it.isNotEmpty()) return it }
    login.loginWarnings().forEach { logger.warn(it) }
    try {
        users.ensureFirstAdmin(login.username, login.password)
    } catch (e: UserException) {
        return listOf("websocket.username/password in config.yaml can't be used for the first admin: ${e.error.explanation}")
    }
    logger.info("Created first admin '${login.username}' from config.yaml; from now on that login is managed in the web app")
    return emptyList()
}

/**
 * `reset-password <username>`: the way back in when no admin can sign in. Prompts for the password so
 * it never lands in shell history or the process list. Returns the process exit code.
 */
suspend fun resetPasswordCommand(
    args: List<String>, users: UserService, readPassword: (prompt: String) -> String?, print: (String) -> Unit,
): Int {
    val name = args.singleOrNull() ?: run {
        print("Usage: $RESET_PASSWORD_COMMAND <username>   (the password is asked for)")
        return 2
    }
    val user = users.find(name) ?: run {
        print("No user named '$name'. Users: ${users.list().joinToString { it.username }.ifEmpty { "none" }}")
        return 1
    }
    val password = readPassword("New password for ${user.username}: ")
    if (password == null || password != readPassword("Repeat password: ")) {
        print("The passwords don't match; nothing was changed.")
        return 1
    }
    try {
        users.setPassword(user.id, password)
    } catch (e: UserException) {
        print("Not changed: ${e.error.explanation}")
        return 1
    }
    print("Password changed. Restart the server to close connections that are already open.")
    return 0
}
