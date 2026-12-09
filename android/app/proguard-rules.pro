# kotlinx.serialization: keep generated serializers for DTOs.
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-keepclassmembers @kotlinx.serialization.Serializable class com.techpulse.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.techpulse.app.**$$serializer { *; }

# Retrofit service interfaces.
-keep,allowobfuscation interface com.techpulse.app.data.remote.TechPulseApi
-keepattributes Exceptions
