package com.sukhdevdabha.billing

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.sukhdevdabha.billing.databinding.ItemMenuBinding

class MenuAdapter(
    private val getQuantity: (Int, PortionType) -> Int,
    private val onDelta: (MenuItem, PortionType, Int, Int) -> Unit,
    private val onLongPress: (MenuItem) -> Unit
) : RecyclerView.Adapter<MenuAdapter.MenuVH>() {

    private var items: List<MenuItem> = emptyList()

    fun submitList(newList: List<MenuItem>) {
        items = newList
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MenuVH {
        val binding = ItemMenuBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MenuVH(binding)
    }

    override fun onBindViewHolder(holder: MenuVH, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class MenuVH(private val b: ItemMenuBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(item: MenuItem) {
            b.tvItemNumber.text = item.number.toString()
            b.tvNameHi.text = item.nameHi
            b.tvNameEn.text = item.nameEn

            b.root.setOnLongClickListener {
                onLongPress(item)
                true
            }
            b.btnEditItem.setOnClickListener {
                onLongPress(item)
            }

            if (item.singlePrice != null) {
                b.layoutHalf.visibility = View.GONE
                b.layoutFull.visibility = View.GONE
                b.layoutSingle.visibility = View.VISIBLE

                val prefix = if (!item.singleLabelHi.isNullOrBlank()) "${item.singleLabelHi} " else ""
                b.tvSingleLabel.text = "${prefix}₹${item.singlePrice}"

                val qty = getQuantity(item.number, PortionType.SINGLE)
                b.tvSingleQty.text = qty.toString()
                b.btnSingleMinus.isEnabled = qty > 0
                b.btnSingleMinus.alpha = if (qty > 0) 1f else 0.3f
                b.layoutSingle.setBackgroundResource(
                    if (qty > 0) R.drawable.bg_portion_active else R.drawable.bg_portion_box
                )

                b.layoutSingle.setOnClickListener { onDelta(item, PortionType.SINGLE, item.singlePrice, 1) }
                b.btnSinglePlus.setOnClickListener { onDelta(item, PortionType.SINGLE, item.singlePrice, 1) }
                b.btnSingleMinus.setOnClickListener { onDelta(item, PortionType.SINGLE, item.singlePrice, -1) }
            } else {
                b.layoutSingle.visibility = View.GONE

                if (item.halfPrice != null) {
                    b.layoutHalf.visibility = View.VISIBLE
                    b.tvHalfLabel.text = "हाफ ₹${item.halfPrice}"
                    val hQty = getQuantity(item.number, PortionType.HALF)
                    b.tvHalfQty.text = hQty.toString()
                    b.btnHalfMinus.isEnabled = hQty > 0
                    b.btnHalfMinus.alpha = if (hQty > 0) 1f else 0.3f
                    b.layoutHalf.setBackgroundResource(
                        if (hQty > 0) R.drawable.bg_portion_active else R.drawable.bg_portion_box
                    )

                    b.layoutHalf.setOnClickListener { onDelta(item, PortionType.HALF, item.halfPrice, 1) }
                    b.btnHalfPlus.setOnClickListener { onDelta(item, PortionType.HALF, item.halfPrice, 1) }
                    b.btnHalfMinus.setOnClickListener { onDelta(item, PortionType.HALF, item.halfPrice, -1) }
                } else {
                    b.layoutHalf.visibility = View.GONE
                }

                if (item.fullPrice != null) {
                    b.layoutFull.visibility = View.VISIBLE
                    b.tvFullLabel.text = "फुल ₹${item.fullPrice}"
                    val fQty = getQuantity(item.number, PortionType.FULL)
                    b.tvFullQty.text = fQty.toString()
                    b.btnFullMinus.isEnabled = fQty > 0
                    b.btnFullMinus.alpha = if (fQty > 0) 1f else 0.3f
                    b.layoutFull.setBackgroundResource(
                        if (fQty > 0) R.drawable.bg_portion_active else R.drawable.bg_portion_box
                    )

                    b.layoutFull.setOnClickListener { onDelta(item, PortionType.FULL, item.fullPrice, 1) }
                    b.btnFullPlus.setOnClickListener { onDelta(item, PortionType.FULL, item.fullPrice, 1) }
                    b.btnFullMinus.setOnClickListener { onDelta(item, PortionType.FULL, item.fullPrice, -1) }
                } else {
                    b.layoutFull.visibility = View.GONE
                }
            }
        }
    }
}
