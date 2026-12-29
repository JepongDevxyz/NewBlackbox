package top.niunaijun.blackboxa.util

import android.content.pm.PackageManager
import android.os.Build
import top.niunaijun.blackbox.utils.DiagLog

/**
 * REQUIRE_SECURE_ENV (Google Play policy opt-out): apps declaring
 * <property android:name="REQUIRE_SECURE_ENV" android:value="1"/> under
 * <application> must not be loaded by on-device container apps.
 * Dual Space / Parallel Space refuse them; DevxyzClone does the same
 * (1.3.1) with a clear Tagalog explanation and no override.
 */
object SecureEnv {
    const val PROPERTY = "REQUIRE_SECURE_ENV"

    /** True only when the property is positively declared. Unreadable or
     *  pre-API-31 (property element is API 31+) returns false, but the
     *  check is logged so a silent pass is never invisible. */
    fun isProtected(pm: PackageManager, packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < 31) {
            DiagLog.log("secure-env skip pkg=$packageName sdk=${Build.VERSION.SDK_INT}")
            return false
        }
        return try {
            val prop = pm.getProperty(PROPERTY, packageName)
            val declared = prop != null && ((prop.isBoolean && prop.boolean)
                    || (prop.isInteger && prop.integer == 1)
                    || (prop.isString && ("1" == prop.string
                        || "true".equals(prop.string, true))))
            DiagLog.log("secure-env check pkg=$packageName declared=$declared")
            declared
        } catch (e: PackageManager.NameNotFoundException) {
            // Property not declared (or package unknown): not protected.
            false
        } catch (e: Exception) {
            DiagLog.log("secure-env check FAIL pkg=$packageName ex=$e")
            false
        }
    }
}
