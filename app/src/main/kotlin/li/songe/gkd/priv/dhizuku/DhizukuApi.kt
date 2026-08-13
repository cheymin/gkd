package li.songe.gkd.priv.dhizuku

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.provider.Settings
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import li.songe.gkd.META
import li.songe.gkd.app
import li.songe.gkd.permission.PermissionStates
import li.songe.gkd.service.A11yService
import li.songe.gkd.util.AndroidTarget
import li.songe.gkd.util.LogUtils
import kotlin.coroutines.resume

enum class DhizukuStatus {
    NotInstalled,
    NotActivated,
    NotAuthorized,
    Authorized,
}

object DhizukuApi {

    private const val DHIZUKU_PACKAGE = "com.rosan.dhizuku"

    private val _statusFlow = MutableStateFlow(DhizukuStatus.NotInstalled)
    val statusFlow: StateFlow<DhizukuStatus> = _statusFlow

    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = try {
            Dhizuku.init(app)
        } catch (e: Throwable) {
            LogUtils.d("Dhizuku init failed", e)
            false
        }
        refreshStatus()
    }

    fun refreshStatus() {
        _statusFlow.value = computeStatus()
    }

    private fun computeStatus(): DhizukuStatus {
        if (!initialized) return DhizukuStatus.NotInstalled
        return try {
            if (Dhizuku.isPermissionGranted()) {
                DhizukuStatus.Authorized
            } else {
                DhizukuStatus.NotAuthorized
            }
        } catch (e: Throwable) {
            LogUtils.d("Dhizuku status check failed", e)
            if (isDhizukuInstalled()) {
                DhizukuStatus.NotActivated
            } else {
                DhizukuStatus.NotInstalled
            }
        }
    }

    private fun isDhizukuInstalled(): Boolean = try {
        app.packageManager.getPackageInfo(DHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    suspend fun requestPermission(): Boolean = suspendCancellableCoroutine { cont ->
        try {
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                @Throws(RemoteException::class)
                override fun onRequestPermission(grantResult: Int) {
                    if (cont.isActive) {
                        cont.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                    }
                }
            })
        } catch (e: Throwable) {
            LogUtils.d("Dhizuku requestPermission failed", e)
            if (cont.isActive) {
                cont.resume(false)
            }
        }
    }

    /**
     * 获取 Dhizuku 身份包装的 DevicePolicyManager。
     * 通过 Dhizuku.binderWrapper 包装 DPM 的底层 binder，
     * 使调用以 DeviceOwner 身份执行。
     * 参见 OwnDroid 的 binderWrapperDevicePolicyManager 实现。
     */
    fun getWrappedDpm(): DevicePolicyManager? = try {
        val ownerComponent = Dhizuku.getOwnerComponent()
        val dhizukuContext = app.createPackageContext(
            ownerComponent.packageName,
            Context.CONTEXT_IGNORE_SECURITY,
        )
        val dpm = dhizukuContext.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager

        val mServiceField = DevicePolicyManager::class.java.getDeclaredField("mService")
        mServiceField.isAccessible = true
        val oldService = mServiceField.get(dpm)!!

        val asBinderMethod = oldService.javaClass.getMethod("asBinder")
        val oldBinder = asBinderMethod.invoke(oldService) as IBinder

        val newBinder = Dhizuku.binderWrapper(oldBinder)

        val stubClass = Class.forName("android.app.admin.IDevicePolicyManager\$Stub")
        val asInterfaceMethod = stubClass.getMethod("asInterface", IBinder::class.java)
        val newService = asInterfaceMethod.invoke(null, newBinder)

        mServiceField.set(dpm, newService)
        dpm
    } catch (e: Throwable) {
        LogUtils.d("Dhizuku getWrappedDpm failed", e)
        null
    }

    fun getOwnerComponent(): ComponentName? = try {
        Dhizuku.getOwnerComponent()
    } catch (e: Throwable) {
        LogUtils.d("Dhizuku getOwnerComponent failed", e)
        null
    }

    /**
     * 通过 DeviceOwner 授予 gkd 所需的全部运行时权限。
     * 权限授予后不可被用户在设置中撤销，实现"授权一次、永久生效"。
     */
    fun grantAllPermissions(dpm: DevicePolicyManager, admin: ComponentName): GrantResult {
        val permissions = buildList {
            add(android.Manifest.permission.WRITE_SECURE_SETTINGS)
            add(android.Manifest.permission.SYSTEM_ALERT_WINDOW)
            if (AndroidTarget.TIRAMISU) {
                add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            add("android.permission.QUERY_ALL_PACKAGES")
            add(PermissionStates.Manifest_permission_GET_APP_OPS_STATS)
        }
        val failed = mutableListOf<String>()
        for (permission in permissions) {
            val ok = try {
                dpm.setPermissionGrantState(
                    admin,
                    META.appId,
                    permission,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            } catch (e: Throwable) {
                LogUtils.d("Dhizuku grant $permission failed", e)
                false
            }
            if (!ok) failed.add(permission)
        }
        return GrantResult(total = permissions.size, failed = failed)
    }

    /**
     * 授予 WRITE_SECURE_SETTINGS 后，通过 Settings.Secure 启用无障碍服务。
     * 与 GkdTileService.switchA11yService 使用的模式一致。
     */
    fun enableA11y(): Boolean = try {
        val names = app.getSecureA11yServices()
        if (names.contains(A11yService.a11yCn)) return true
        app.putSecureInt(Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        names.add(A11yService.a11yCn)
        app.putSecureA11yServices(names)
        true
    } catch (e: Throwable) {
        LogUtils.d("Dhizuku enableA11y failed", e)
        false
    }

    /**
     * 执行完整授权流程：请求 Dhizuku 权限 → 授予运行时权限 → 启用无障碍。
     * 返回 null 表示成功，非 null 为错误消息。
     */
    suspend fun authorize(): String? = withContext(Dispatchers.IO) {
        init()
        when (computeStatus()) {
            DhizukuStatus.NotInstalled -> return@withContext "未安装 Dhizuku"
            DhizukuStatus.NotActivated -> return@withContext "Dhizuku 未激活为设备所有者"
            DhizukuStatus.NotAuthorized -> {
                val granted = requestPermission()
                refreshStatus()
                if (!granted) return@withContext "Dhizuku 授权被拒绝"
            }
            DhizukuStatus.Authorized -> {}
        }

        val dpm = getWrappedDpm()
            ?: return@withContext "无法获取 DevicePolicyManager"
        val admin = getOwnerComponent()
            ?: return@withContext "无法获取 Dhizuku 管理组件"

        val grantResult = grantAllPermissions(dpm, admin)
        if (grantResult.failed.isNotEmpty()) {
            LogUtils.d("Dhizuku 部分权限授予失败: ${grantResult.failed}")
        }

        val a11yOk = enableA11y()

        PermissionStates.refreshAll()

        when {
            grantResult.failed.isNotEmpty() && !a11yOk ->
                "权限授予部分失败(${grantResult.failed.size}/${grantResult.total})，且无障碍启用失败"
            grantResult.failed.isNotEmpty() ->
                "权限授予部分失败(${grantResult.failed.size}/${grantResult.total})，无障碍已启用"
            !a11yOk ->
                "权限授予成功，但无障碍启用失败"
            else -> null
        }
    }
}

data class GrantResult(
    val total: Int,
    val failed: List<String>,
) {
    val succeeded get() = total - failed.size
}
