package com.example.ui.theme

import androidx.annotation.StringRes
import com.example.R

/**
 * The three canonical appearance themes of Oasis Corp.
 *
 * - [BLACK]: Default deep charcoal and subtle gray gradient aesthetic.
 * - [WHITE]: Clean light counterpart with dark ink and soft gray surfaces.
 * - [AMOLED]: True #000000 canvas with sharp hairline separation and minimal luminance.
 */
enum class OasisThemeMode(
  val storageKey: String,
  @param:StringRes val labelRes: Int,
  @param:StringRes val descriptionRes: Int,
) {
  BLACK(
    storageKey = "black",
    labelRes = R.string.theme_black_name,
    descriptionRes = R.string.theme_black_desc,
  ),
  WHITE(
    storageKey = "white",
    labelRes = R.string.theme_white_name,
    descriptionRes = R.string.theme_white_desc,
  ),
  AMOLED(
    storageKey = "amoled",
    labelRes = R.string.theme_amoled_name,
    descriptionRes = R.string.theme_amoled_desc,
  );

  companion object {
    fun fromStorageKey(key: String?): OasisThemeMode =
      entries.firstOrNull { it.storageKey == key } ?: BLACK
  }
}
