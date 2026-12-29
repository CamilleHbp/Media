-dontobfuscate

# -renamesourcefileattribute SourceFile

# -keepattributes Exceptions

-keepattributes SourceFile,LineNumberTable
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepattributes Signature, InnerClasses, EnclosingMethod

# -keep class ac.mdiq.podcini.** { *; }
# -keepclassmembers class ac.mdiq.podcini** {*;}

-dontwarn com.google.re2j.Matcher
-dontwarn com.google.re2j.Pattern
-dontwarn java.beans.**
-dontwarn org.mozilla.javascript.**

# -allowaccessmodification
# -dontskipnonpubliclibraryclassmembers

# -optimizations !class/merging/vertical,!class/merging/horizontal
# -optimizations !method/propagation/parameter,!method/marking/private
# -optimizations !code/simplification/inline,!code/merging/*

# -optimizations !code/simplification/inline,!code/merging/*,!class/merging/*,!method/propagation/parameter

-keep class ac.mdiq.podcini.storage.tags.NativeTagCodec { *; }

# ONNX Runtime looks up its Java types and members from JNI.
-keep class ai.onnxruntime.** { *; }
