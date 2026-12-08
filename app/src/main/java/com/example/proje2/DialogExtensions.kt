package com.example.proje2

import android.app.AlertDialog
import android.graphics.Color

// 🌟 Bu fonksiyon projedeki tüm uyarı pencerelerini otomatik olarak Android TV kumandasına uyumlu yapar
fun AlertDialog.makeTvFriendly() {
    this.setOnShowListener {
        // Tamam / Pozitif butonu kumanda dostu yapıyoruz
        val positiveButton = this.getButton(AlertDialog.BUTTON_POSITIVE)
        positiveButton?.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus() // Pencere açıldığında ilk odak bu butona gelir
            setTextColor(Color.WHITE)

            // Kumanda ile üzerine gelindiğinde büyüme ve renk değişimi efekti
            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(100).start()
                    v.setBackgroundColor(Color.parseColor("#00E5FF")) // Seçili Mavi Tonu
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                    v.setBackgroundColor(Color.parseColor("#2A2A3D")) // Normal Arka Plan
                }
            }
        }

        // İptal / Negatif butonu kumanda dostu yapıyoruz
        val negativeButton = this.getButton(AlertDialog.BUTTON_NEGATIVE)
        negativeButton?.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(Color.WHITE)

            setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(100).start()
                    v.setBackgroundColor(Color.parseColor("#FF5252")) // Seçili Kırmızı Tonu
                } else {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                    v.setBackgroundColor(Color.parseColor("#2A2A3D"))
                }
            }
        }
    }
}