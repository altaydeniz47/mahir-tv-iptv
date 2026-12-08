package com.example.proje2

import android.app.Activity
import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.appcompat.app.AlertDialog

fun Activity.makeScreenTvFriendly() {
    val rootView = this.window.decorView
    applyTvFocusRecursively(rootView)
    // Hata Kaynağı Olan Global Animasyonu Kaldırdık:
    // Artık çerçeve çizme işi tamamen XML (selector) dosyalarına bırakıldı.
}

fun Dialog.makeDialogTvFriendly() {
    val rootView = this.window?.decorView ?: return
    applyTvFocusRecursively(rootView)
    // Global animasyon kaldırıldı.
}

fun AlertDialog.makeAlertTvFriendly() {
    this.setOnShowListener {
        val rootView = this.window?.decorView ?: return@setOnShowListener
        applyTvFocusRecursively(rootView)
        // Global animasyon kaldırıldı.

        this.getButton(AlertDialog.BUTTON_POSITIVE)?.isFocusable = true
        this.getButton(AlertDialog.BUTTON_NEGATIVE)?.isFocusable = true
        this.getButton(AlertDialog.BUTTON_NEUTRAL)?.isFocusable = true
    }
}

private fun applyTvFocusRecursively(view: View) {
    if (view is EditText) {
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        return
    }

    if (view.isClickable || view is Button) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
    }

    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            applyTvFocusRecursively(view.getChildAt(i))
        }
    }
}

// SORUNLU BÖLÜM: addGlobalFocusAnimation fonksiyonu TAMAMEN SİLİNDİ.
// Çünkü XML üzerinden verdiğimiz kalıcı çerçeveyi (state_activated) zorla ezip siliyordu.