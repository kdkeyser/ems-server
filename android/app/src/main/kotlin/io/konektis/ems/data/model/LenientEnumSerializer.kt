package io.konektis.ems.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Reads a value a newer server may have added as [unknown], instead of failing on the whole message
 * and losing the connection. Only for values that are shown, never for ones that control something.
 */
open class LenientEnumSerializer<E : Enum<E>>(
    name: String, private val values: List<E>, private val unknown: E, private val wire: (E) -> String,
) : KSerializer<E> {
    override val descriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(wire(value))
    override fun deserialize(decoder: Decoder): E = decoder.decodeString().let { text -> values.find { wire(it) == text } ?: unknown }
}
