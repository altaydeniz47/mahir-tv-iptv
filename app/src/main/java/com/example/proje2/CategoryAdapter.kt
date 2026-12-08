package com.example.proje2

import android.app.AlertDialog
import android.graphics.Color
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class CategoryAdapter(
    private val categoryList: List<String>,
    private val onCategoryClick: (Int, String) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.CategoryViewHolder>() {

    private var selectedPosition = 0

    class CategoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val txtCategory: TextView = itemView.findViewById(R.id.txtCategoryName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category, parent, false)
        return CategoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        val categoryName = categoryList[position]
        val context = holder.itemView.context

        holder.txtCategory.text = categoryName
        holder.txtCategory.textSize = 14f

        holder.itemView.background = context.getDrawable(R.drawable.bg_category_item_selector)

        // --- 🌟 TELEFON VE TV KUMANDA UYUMU ---
        holder.itemView.isFocusable = true
        holder.itemView.isFocusableInTouchMode = true
        holder.itemView.isClickable = true
        holder.itemView.isLongClickable = true // Uzun tıklama aktif

        val isSelected = (selectedPosition == position)

        holder.itemView.isSelected = isSelected
        holder.itemView.isActivated = isSelected
        holder.txtCategory.setTextColor(Color.parseColor("#FFFFFF"))

        // --- 🌟 KISA TIKLAMA ---
        holder.itemView.setOnClickListener {
            val previousPosition = selectedPosition
            selectedPosition = holder.adapterPosition
            notifyItemChanged(previousPosition)
            notifyItemChanged(selectedPosition)
            onCategoryClick(selectedPosition, categoryName)
        }

        // --- 🌟 UZUN TIKLAMA ---
        holder.itemView.setOnLongClickListener {
            val options = arrayOf("❌ İptal")
            AlertDialog.Builder(context)
                .setTitle("$categoryName İşlemleri")
                .setItems(options) { dialog, _ -> dialog.dismiss() }
                .show()
            true // Kapanma hatasını çözer
        }

        // --- 🌟 SAĞ YÖN TUŞU İLE KANALLARA DİREKT GEÇİŞ ---
        holder.itemView.setOnKeyListener { v, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                val recyclerViewChannels = v.rootView.findViewById<RecyclerView>(R.id.recyclerViewChannels)
                if (recyclerViewChannels != null) {
                    val firstChild = recyclerViewChannels.layoutManager?.findViewByPosition(0)
                    if (firstChild != null) {
                        firstChild.requestFocus()
                    } else {
                        recyclerViewChannels.requestFocus()
                    }
                }
                return@setOnKeyListener true
            }
            false
        }

        // --- 🌟 KUMANDA İLE ÜZERİNE GELİNCE ---
        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                val currentPosition = holder.adapterPosition
                if (currentPosition != RecyclerView.NO_POSITION && currentPosition != selectedPosition) {
                    val previousPosition = selectedPosition
                    selectedPosition = currentPosition
                    notifyItemChanged(previousPosition)
                    notifyItemChanged(selectedPosition)
                    onCategoryClick(selectedPosition, categoryName)
                }
            }
        }
    }

    override fun getItemCount(): Int = categoryList.size
}