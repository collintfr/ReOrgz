// Empty stand-ins for the parts of kotlinx.serialization that :core names, so that the comparison
// needs only the Kotlin compiler. Nothing here runs.
package kotlinx.serialization

import kotlin.reflect.KClass

@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY, AnnotationTarget.TYPE)
annotation class Serializable(val with: KClass<*> = Any::class)

interface KSerializer<T> {
    val descriptor: Any
    fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: T)
    fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): T
}
