package com.example.streamplayer

import android.content.res.ColorStateList
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors

/** Shared semantic roles for the History entry and the legacy Locked Folder cards. */
internal fun MaterialCardView.applyVaultCardColors() {
    setCardBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerLow))
    setStrokeColor(ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant)))
    rippleColor = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorControlHighlight))
}
