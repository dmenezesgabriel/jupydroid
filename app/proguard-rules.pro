# R8's rules for the release build, and the two things it must not obscure.

# The error log is this app's only crash report: `ErrorLogUncaughtExceptionHandler` records an
# uncaught throwable's class name and `stackTraceToString()`, and Settings -> Diagnostics shows
# what it wrote. Nothing uploads `app/build/outputs/mapping/release/mapping.txt`, so an obfuscated
# frame would reach the person reading the log as `a.b.c` with no way back. Names are a small part
# of the dex; shrinking and optimization still run over everything here.
# (app/src/main/java/com/jupydroid/app/data/crash/ErrorLogUncaughtExceptionHandler.kt)
-keepnames class com.jupydroid.** { *; }

# The same log shows `Foo.kt:41`, and R8 strips both attributes unless asked to keep them. They are
# the frame's file and line, not its original source text, so nothing of the build leaks.
-keepattributes SourceFile,LineNumberTable

# zstd-jni's decompressor reads its Java fields from native code by name: `initDStream` calls
# `GetFieldID` on the stream it was handed (com.github.luben:zstd-jni
# `ZstdInputStreamNoFinalizer.c`). R8 renames a field nothing in Java reads, and the lookup fails
# inside JNI - on the device that is an ART abort, not an exception, so a Space whose payload is
# re-extracted never starts. Widened, not copied: the library's whole surface is native-facing.
-keep class com.github.luben.zstd.** { *; }
