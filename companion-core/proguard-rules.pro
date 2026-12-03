# Keep rules for the capture companion. The default optimize rules and Compose consumer rules cover the placeholder UI.

# iroh's uniffi bindings and JNA find classes and fields by name from native code.
-keep class computer.iroh.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**
