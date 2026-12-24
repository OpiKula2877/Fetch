package dagger.hilt

import kotlin.reflect.KClass

// On the phone Hilt puts the pieces together. Here an account is a Dagger component of its own, so that several can
// run at once; these names only let the shared code compile as it is.

@Retention(AnnotationRetention.BINARY)
annotation class InstallIn(vararg val value: KClass<*>)
