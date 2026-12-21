# 放映厅 混淆规则（release 已启用 R8 + 资源压缩）
# 业务类没有反射/JSON 反射，可由 R8 正常裁剪与混淆；Media3 保留以防内部反射。
-keep class androidx.media3.** { *; }
-keep class androidx.media3.common.util.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
