# kotlinx.serialization keeps its serializers in synthetic companions that R8
# cannot see are used. Without these the release build decodes profiles fine in
# debug and throws SerializationException in release.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.coltstreamdeck.deck.**$$serializer { *; }
-keepclassmembers class com.coltstreamdeck.deck.** {
    *** Companion;
}
-keepclasseswithmembers class com.coltstreamdeck.deck.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# The Action hierarchy is dispatched by name at runtime.
-keep class com.coltstreamdeck.deck.core.model.Action { *; }
-keep class com.coltstreamdeck.deck.core.model.Action$* { *; }

# OkHttp ships references to optional platform classes.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Compose keeps enough metadata on its own; silence the noise.
-dontwarn androidx.compose.**
