# Les méthodes natives sont liées par nom (JNI) : ne pas renommer.
-keep class com.nothing.files.engine.NativeEngine { *; }
-keepclasseswithmembernames class * { native <methods>; }
