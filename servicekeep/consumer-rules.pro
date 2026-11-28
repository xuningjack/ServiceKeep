# ServiceKeep consumer R8 / ProGuard rules
-keep class jack.com.servicekeep.service.** { *; }
-keep class jack.com.servicekeep.receiver.** { *; }
-keep class jack.com.servicekeep.manager.KeepAliveManager { *; }
-keep class jack.com.servicekeep.KeepAliveConfig { *; }
-keep interface jack.com.servicekeep.KeepAliveWorkListener { *; }
