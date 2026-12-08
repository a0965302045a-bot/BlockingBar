package com.example.blockingbar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var btnOpenInGameEdit: Button
    private lateinit var btnStartBlocking: Button
    private lateinit var btnStopService: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        btnOpenInGameEdit = findViewById(R.id.btnOpenInGameEdit)
        btnStartBlocking = findViewById(R.id.btnStartBlocking)
        btnStopService = findViewById(R.id.btnStopService)

        requestNotificationPermissionIfNeeded()

        btnOpenInGameEdit.setOnClickListener {
            if (!ensureOverlayPermission()) return@setOnClickListener
            sendServiceAction(BlockingBarService.ACTION_ENTER_EDIT)
            Toast.makeText(this, "已開啟遊戲內調整面板，請直接切換至遊戲調整", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        }

        btnStartBlocking.setOnClickListener {
            if (!ensureOverlayPermission()) return@setOnClickListener
            sendServiceAction(BlockingBarService.ACTION_START_BLOCKING)
            Toast.makeText(this, "已進入純阻斷模式，下拉通知列可隨時重新調整", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        }

        btnStopService.setOnClickListener {
            stopService(Intent(this, BlockingBarService::class.java))
            tvStatus.postDelayed({ refreshStatus() }, 150)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        when {
            !BlockingBarService.isRunning -> {
                tvStatus.text = "目前狀態：未啟動"
                btnOpenInGameEdit.text = "啟動並在遊戲內調整（自動縮小）"
            }
            BlockingBarService.isEditMode -> {
                tvStatus.text = "目前狀態：遊戲內調整模式（面板顯示中）"
                btnOpenInGameEdit.text = "回到遊戲繼續調整"
            }
            else -> {
                tvStatus.text = "目前狀態：純阻斷運作中（面板已隱藏）"
                btnOpenInGameEdit.text = "重新顯示遊戲內調整面板"
            }
        }
    }

    private fun ensureOverlayPermission(): Boolean {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "請先開啟「顯示在其他應用程式上層」權限", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return false
        }
        return true
    }

    private fun sendServiceAction(actionName: String) {
        val intent = Intent(this, BlockingBarService::class.java).apply {
            action = actionName
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }
}
