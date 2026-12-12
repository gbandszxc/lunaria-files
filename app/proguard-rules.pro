# SMBJ/MBassador 的可选 Java EL 与 Kerberos 认证路径不用于当前 Android NTLM 登录。
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**

# dcerpc 的 RMI 序列化分支在 Android 上不可用，也不会被 SMB 登录路径触发。
-dontwarn java.rmi.UnmarshalException

# libmpv-android 通过 JNI 回调 MPVLib 方法。
-keep class dev.jdtech.mpv.MPVLib { *; }
-keep class com.github.gbandszxc.lunariafiles.domain.NativePhotoDecoder { native <methods>; }
-keep class net.sf.sevenzipjbinding.** { *; }
