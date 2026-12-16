# sherpa-onnx JNI resolves native methods by their Kotlin/JVM class and method names.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class com.k2fsa.sherpa.onnx.** {
    native <methods>;
}
