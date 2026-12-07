# TVS Live ProGuard 规则
# Media3 相关保留
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# jlayer（MP2 软解）：只用到 decoder 包，player 包引用了 JavaSE 的 javax.sound
-dontwarn javazoom.jl.player.**
-dontwarn javax.sound.**
-keep class javazoom.jl.decoder.** { *; }
