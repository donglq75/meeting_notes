# sherpa-onnx JNI resolves native methods by their Kotlin/JVM class and method names.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class com.k2fsa.sherpa.onnx.** {
    native <methods>;
}

# Optional transitive integrations referenced by MSAL/Nimbus metadata but not
# required by this app's authentication flows. Do not bundle duplicate providers.
-dontwarn com.google.auto.value.**
-dontwarn com.google.crypto.tink.**
-dontwarn edu.umd.cs.findbugs.annotations.**
-dontwarn org.bouncycastle.**
-dontwarn io.opentelemetry.api.baggage.**
