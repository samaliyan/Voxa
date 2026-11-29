# Called from native code (whisper_jni.cpp) by name.
-keep class io.github.samaliyan.voxa.Whisper { native <methods>; }
-keep interface io.github.samaliyan.voxa.Whisper$Listener { *; }
-keep class * implements io.github.samaliyan.voxa.Whisper$Listener { *; }
