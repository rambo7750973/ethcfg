# Default ProGuard rules for the debug-first build.
# Shizuku 的 provider 与 user service 都是按类名反射加载的，必须保留。
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class com.ethcfg.app.shell.ShellUserService { *; }
-keep class com.ethcfg.app.shell.ICommandService { *; }
-keep class com.ethcfg.app.shell.ICommandService$Stub { *; }
