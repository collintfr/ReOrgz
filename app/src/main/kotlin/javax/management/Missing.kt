package javax.management

/**
 * Android lacks these two classes, but the SSH library looks for them each time it reports a failure.
 * Without them, every failure becomes "remote hung up unexpectedly", and the real reason is lost.
 */
class ReflectionException(private val target: Exception?) : Exception(target) {
    fun getTargetException(): Exception? = target
}

class MBeanException(private val target: Exception?) : Exception(target) {
    fun getTargetException(): Exception? = target
}
