package kotlinx.serialization.descriptors

enum class PrimitiveKind { STRING }
fun PrimitiveSerialDescriptor(name: String, kind: PrimitiveKind): Any = name + kind
