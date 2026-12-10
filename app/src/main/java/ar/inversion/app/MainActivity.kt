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

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) ensureBluetoothOn() else vm.scanError = "Sin permisos de Bluetooth y ubicación la app no puede leer los sensores"
    }
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.startBluetooth() }

    private fun neededPerms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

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
        val missing = neededPerms().filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) ensureBluetoothOn() else perms.launch(missing.toTypedArray())
    }
}
