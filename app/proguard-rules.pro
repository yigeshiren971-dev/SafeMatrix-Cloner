# 保护沙盒核心反射与 Hook Stub 类不被破坏签名
-keep class com.safematrix.cloner.engine.stub.** { *; }
-keep class com.safematrix.cloner.engine.nativebridge.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn android.app.**
-dontwarn android.content.pm.**
-dontwarn android.os.**
-dontwarn com.android.apksig.**
-keep class com.android.apksig.** { *; }
