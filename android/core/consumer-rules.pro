# JNA and the UniFFI bindings are called reflectively from native code and by
# name through JNA's Library proxies: keep them intact.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class * implements com.sun.jna.** { *; }
-keep class app.gamevault.core.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
