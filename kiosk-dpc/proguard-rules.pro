# Strip verbose and debug logs in release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Keep DeviceAdminReceiver and BootReceiver entrypoints.
-keep public class com.personalai.kiosk.dpc.admin.KioskDeviceAdminReceiver
-keep public class com.personalai.kiosk.dpc.recovery.KioskBootManager
-keep public class com.personalai.kiosk.dpc.launcher.KioskHomeActivity
-keep public class com.personalai.kiosk.dpc.maintenance.KioskAdminActivity
-keep public class com.personalai.kiosk.dpc.provisioning.GetProvisioningModeActivity
-keep public class com.personalai.kiosk.dpc.provisioning.PolicyComplianceActivity
-keep public class com.personalai.kiosk.dpc.maintenance.KioskInstallResultReceiver

# Keep kotlinx.serialization models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class com.personalai.kiosk.dpc.** {
    kotlinx.serialization.KSerializer serializer(...);
}
