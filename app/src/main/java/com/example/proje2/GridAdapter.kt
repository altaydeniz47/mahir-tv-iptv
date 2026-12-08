package com.example.proje2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.LazyHeaders

class GridAdapter(private val itemList: List<Channel>) : RecyclerView.Adapter<GridAdapter.GridViewHolder>() {

    private var selectedPosition = 0

    class GridViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val txtTitle: TextView = itemView.findViewById(R.id.txtVodName)
        val imgPoster: ImageView? = itemView.findViewById(R.id.imgVodPoster)
    }

    private fun cleanEncoding(input: String?): String {
        if (input.isNullOrBlank()) return ""
        return try {
            input.replace("â€™", "'").replace("â€œ", "\"").replace("â€", "\"")
                .replace("Ãœ", "Ü").replace("Ã¼", "ü").replace("ÅŸ", "ş")
                .replace("Åž", "Ş").replace("Ä°", "İ").replace("Ä±", "ı")
                .replace("Ã–", "Ö").replace("Ã¶", "ö").replace("Ã‡", "Ç")
                .replace("Ã§", "ç").replace("ÄŸ", "ğ").replace("Äž", "Ğ")
        } catch (e: Exception) { input }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GridViewHolder {
        // Gruplar/Kategoriler için de standart VOD tasarımını kullanır (çakışmayı önler)
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_vod, parent, false)
        return GridViewHolder(view)
    }

    override fun onBindViewHolder(holder: GridViewHolder, position: Int) {
        val item = itemList[position]

        val group = if (item.groupTitle.isNullOrEmpty()) "" else cleanEncoding(item.groupTitle)
        holder.txtTitle.text = if (group.isNotEmpty()) group else cleanEncoding(item.title)

        val prefs = holder.itemView.context.getSharedPreferences("IPTV_Prefs", Context.MODE_PRIVATE)
        val focusColorStr = prefs.getString("theme_focus_color", "#00E5FF") ?: "#00E5FF"
        val focusColor = try { Color.parseColor(focusColorStr) } catch (e: Exception) { Color.parseColor("#00E5FF") }

        val thicknessIndex = prefs.getInt("focus_border_thickness", 1)
        val strokeWidth = when (thicknessIndex) { 0 -> 2; 1 -> 5; 2 -> 9; else -> 5 }

        val focusShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f
            setStroke(strokeWidth, focusColor)
            setColor(Color.parseColor("#2C3148"))
        }

        val defaultShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f
            setColor(Color.TRANSPARENT)
        }

        fun updateUI(hasFocus: Boolean) {
            if (hasFocus) {
                holder.itemView.background = focusShape
                holder.itemView.animate().scaleX(1.05f).scaleY(1.05f).setDuration(150).start()
                holder.txtTitle.setTextColor(focusColor)
            } else {
                holder.itemView.background = defaultShape
                holder.itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()
                holder.txtTitle.setTextColor(Color.WHITE)
            }
        }

        updateUI(position == selectedPosition || holder.itemView.hasFocus())

        holder.itemView.isFocusable = true
        holder.itemView.isFocusableInTouchMode = false
        holder.itemView.isClickable = true

        holder.itemView.setOnClickListener {
            val oldPosition = selectedPosition
            selectedPosition = holder.bindingAdapterPosition
            notifyItemChanged(oldPosition)
            notifyItemChanged(selectedPosition)
        }

        holder.itemView.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                val oldPos = selectedPosition
                selectedPosition = holder.bindingAdapterPosition
                notifyItemChanged(oldPos)
                notifyItemChanged(selectedPosition)
            }
            updateUI(hasFocus)
        }

        // 🌟 GLIDE BELLEK OPTİMİZASYONU
        val logoUrl = (item.logo?.takeIf { it.isNotBlank() } ?: item.logoUrl)?.trim()?.replace(" ", "%20")

        if (holder.imgPoster != null) {
            if (!logoUrl.isNullOrEmpty()) {
                val glideUrl = GlideUrl(logoUrl, LazyHeaders.Builder().addHeader("User-Agent", "Mozilla/5.0").build())
                Glide.with(holder.itemView.context)
                    .load(glideUrl)
                    .override(300, 450)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .placeholder(android.R.drawable.ic_menu_slideshow)
                    .error(android.R.drawable.ic_menu_slideshow)
                    .into(holder.imgPoster)
            } else {
                holder.imgPoster.setImageResource(android.R.drawable.ic_menu_slideshow)
            }
        }
    }

    override fun getItemCount(): Int = itemList.size
}