# Keep JSch reflection-loaded crypto / cipher / kex implementations
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
