package ar.inversion.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val vm: TowerViewModel by viewModels()

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startIfAllowed() }
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.startBluetooth() }

    /** Sin estos no se puede leer ningún equipo. En Android 12+ la ubicación solo se usa para el registro de trabajos. */
    private val bluetoothPerms: List<String> =
        if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    /** Android 12 ignora el pedido de ubicación precisa si no va junto con la aproximada. */
    private val allPerms: List<String> =
        (bluetoothPerms + Manifest.permission.ACCESS_FINE_LOCATION + Manifest.permission.ACCESS_COARSE_LOCATION).distinct()

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun startIfAllowed() {
        if (bluetoothPerms.all(::granted)) ensureBluetoothOn()
        else vm.scanError = if (Build.VERSION.SDK_INT >= 31) "Falta el permiso \"Dispositivos cercanos\": activalo en los ajustes de Android para esta app"
                            else "Falta el permiso de ubicación precisa: activalo en los ajustes de Android para esta app"
    }

    @Suppress("DEPRECATION")
    private fun ensureBluetoothOn() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter != null && !adapter.isEnabled) {
            try { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: SecurityException) { vm.startBluetooth() }
        } else vm.startBluetooth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val dark = when (vm.themeMode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
            val pal = if (dark) NightPalette else DayPalette
            CompositionLocalProvider(LocalPal provides pal) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = pal.accent, background = pal.bg, surface = pal.panel)
                                            else lightColorScheme(primary = pal.accent, background = pal.bg, surface = pal.panel)) {
                    AppScreen(vm)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (allPerms.all(::granted)) startIfAllowed()
        else if (!vm.permissionsAsked) { vm.permissionsAsked = true; perms.launch(allPerms.toTypedArray()) }
        else startIfAllowed()
    }
}
