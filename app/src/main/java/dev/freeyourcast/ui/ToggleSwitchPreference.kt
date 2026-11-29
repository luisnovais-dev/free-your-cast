package dev.freeyourcast.ui

import android.content.Context
import android.util.AttributeSet
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat

/**
 * SwitchPreferenceCompat com o seletor do mock ([ToggleView]).
 *
 * O SwitchPreferenceCompat só sincroniza o estado com SwitchCompat/Switch; ao bindar,
 * a [ToggleView] recebe o valor atual da preferência (persistido em SharedPreferences).
 */
class ToggleSwitchPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SwitchPreferenceCompat(context, attrs) {

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        (holder.findViewById(android.R.id.switch_widget) as? ToggleView)?.isChecked = isChecked
    }
}
