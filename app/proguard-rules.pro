# Plugin discovery goes through java.util.ServiceLoader, reading
# META-INF/services/com.superin.platform.sdk.AppEntry. R8 sees no call site
# for these classes or their constructors, so without these rules it strips
# them and the Apps list is silently empty in a release build.
#
# Deliberately a plain -keep (no allowobfuscation): the service file lists
# fully-qualified names, and not renaming them removes any dependence on R8
# rewriting that resource correctly.
#
# The interface itself must also be kept: the service file's *name* is
# META-INF/services/<AppEntry's FQCN>. If R8 renames the AppEntry interface,
# it adapts the resource file's name to match, even though the implementer
# class listed inside was correctly preserved by the rule below.
-keep interface com.superin.platform.sdk.AppEntry
-keep class * implements com.superin.platform.sdk.AppEntry {
    public <init>();
}

# kotlinx.serialization generates a synthetic serializer per @Serializable
# class, reached reflectively via Companion.serializer(). Ktor's
# ContentNegotiation resolves those at runtime.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class **$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    *** serializer(...);
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
