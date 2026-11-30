# SMBJ/MBassador 的可选 Java EL 与 Kerberos 认证路径不用于当前 Android NTLM 登录。
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**

# dcerpc 的 RMI 序列化分支在 Android 上不可用，也不会被 SMB 登录路径触发。
-dontwarn java.rmi.UnmarshalException

# LibVLC 通过 JNI 按类名与方法名访问 Java 绑定。
-keep class org.videolan.libvlc.** { *; }
-keep class net.sf.sevenzipjbinding.** { *; }
