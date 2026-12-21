package dev.ysntrkc.focusflow.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * An optional field of a PATCH body. [Absent] leaves the server's value alone and is never sent;
 * `Value(null)` clears it. Mirrors `PatchValue` in the api.
 *
 * Needs a `Json` with `encodeDefaults = false` (as [ApiJson]), so an [Absent] default is omitted.
 */
@Serializable(with = PatchSerializer::class)
public sealed interface Patch<out T> {
    public data object Absent : Patch<Nothing>

    public data class Value<out T>(val value: T) : Patch<T>
}

public class PatchSerializer<T>(private val inner: KSerializer<T>) : KSerializer<Patch<T>> {
    override val descriptor: SerialDescriptor = inner.descriptor

    override fun serialize(encoder: Encoder, value: Patch<T>) {
        when (value) {
            is Patch.Value -> encoder.encodeSerializableValue(inner, value.value)
            Patch.Absent -> error("Patch.Absent must stay the property's default so it is never encoded")
        }
    }

    override fun deserialize(decoder: Decoder): Patch<T> = Patch.Value(decoder.decodeSerializableValue(inner))
}
