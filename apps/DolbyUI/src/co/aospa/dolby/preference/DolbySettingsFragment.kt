/*
 * Copyright (C) 2023-24 Paranoid Android
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package co.aospa.dolby.preference

import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.widget.Toast
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.Preference.OnPreferenceChangeListener
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import co.aospa.dolby.DolbyConstants.Companion.PREF_BASS
import co.aospa.dolby.DolbyConstants.Companion.PREF_DIALOGUE
import co.aospa.dolby.DolbyConstants.Companion.PREF_DIALOGUE_AMOUNT
import co.aospa.dolby.DolbyConstants.Companion.PREF_ENABLE
import co.aospa.dolby.DolbyConstants.Companion.PREF_HP_VIRTUALIZER
import co.aospa.dolby.DolbyConstants.Companion.PREF_IEQ
import co.aospa.dolby.DolbyConstants.Companion.PREF_PRESET
import co.aospa.dolby.DolbyConstants.Companion.PREF_PROFILE
import co.aospa.dolby.DolbyConstants.Companion.PREF_RESET
import co.aospa.dolby.DolbyConstants.Companion.PREF_SPK_VIRTUALIZER
import co.aospa.dolby.DolbyConstants.Companion.PREF_STEREO_WIDENING
import co.aospa.dolby.DolbyConstants.Companion.PREF_VOLUME
import co.aospa.dolby.DolbyConstants.Companion.dlog
import co.aospa.dolby.DolbyController
import co.aospa.dolby.R
import com.android.settingslib.widget.MainSwitchPreference
import com.android.settingslib.widget.SettingsBasePreferenceFragment

class DolbySettingsFragment : SettingsBasePreferenceFragment(),
    OnPreferenceChangeListener {

    private val switchBar by lazy {
        findPreference<MainSwitchPreference>(PREF_ENABLE)!!
    }
    private val profilePref by lazy {
        findPreference<ListPreference>(PREF_PROFILE)!!
    }
    private val presetPref by lazy {
        findPreference<Preference>(PREF_PRESET)!!
    }
    private val ieqPref by lazy {
        findPreference<DolbyIeqPreference>(PREF_IEQ)!!
    }
    private val stereoPref by lazy {
        findPreference<SeekBarPreference>(PREF_STEREO_WIDENING)!!
    }
    private val dialoguePref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_DIALOGUE)!!
    }
    private val dialogueAmountPref by lazy {
        findPreference<SeekBarPreference>(PREF_DIALOGUE_AMOUNT)!!
    }
    private val bassPref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_BASS)!!
    }
    private val hpVirtPref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_HP_VIRTUALIZER)!!
    }
    private val spkVirtPref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_SPK_VIRTUALIZER)!!
    }
    private val volumePref by lazy {
        findPreference<SwitchPreferenceCompat>(PREF_VOLUME)!!
    }
    private val resetPref by lazy {
        findPreference<Preference>(PREF_RESET)!!
    }

    private val dolbyController by lazy { DolbyController.getInstance(requireContext()) }
    private val audioManager by lazy { requireContext().getSystemService(AudioManager::class.java) }
    private val handler = Handler()

    private var isOnSpeaker = true
        set(value) {
            if (field == value) return
            field = value
            dlog(TAG, "setIsOnSpeaker($value)")
            updateProfileSpecificPrefs()
        }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesAdded")
            updateSpeakerState()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesRemoved")
            updateSpeakerState()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        dlog(TAG, "onCreatePreferences")

        val profile = dolbyController.profile
        preferenceManager.preferenceDataStore = DolbyPreferenceStore(requireContext()).also {
            it.profile = profile
        }

        setPreferencesFromResource(R.xml.dolby_settings, rootKey)

        val dsOn = dolbyController.dsOn
        switchBar.addOnSwitchChangeListener { _, isChecked ->
            dlog(TAG, "switchBar -> $isChecked")
            dolbyController.dsOn = isChecked
            profilePref.setEnabled(isChecked)
            updateProfileSpecificPrefs()
        }
        switchBar.onPreferenceChangeListener = this
        switchBar.isChecked = dsOn

        profilePref.onPreferenceChangeListener = this
        profilePref.setEnabled(dsOn)
        profilePref.apply {
            if (entryValues.contains(profile.toString())) {
                summary = "%s"
                value = profile.toString()
            } else {
                summary = getString(R.string.dolby_unknown)
            }
        }

        hpVirtPref.onPreferenceChangeListener = this
        spkVirtPref.onPreferenceChangeListener = this
        stereoPref.onPreferenceChangeListener = this
        dialoguePref.onPreferenceChangeListener = this
        dialogueAmountPref.onPreferenceChangeListener = this
        bassPref.onPreferenceChangeListener = this
        volumePref.onPreferenceChangeListener = this
        ieqPref.onPreferenceChangeListener = this

        resetPref.setOnPreferenceClickListener {
            dolbyController.resetProfileSpecificSettings()
            updateProfileSpecificPrefs()
            Toast.makeText(
                requireContext(),
                getString(R.string.dolby_reset_profile_toast, profilePref.summary),
                Toast.LENGTH_SHORT
            ).show()
            true
        }

        audioManager!!.registerAudioDeviceCallback(audioDeviceCallback, handler)
        updateSpeakerState()
        updateProfileSpecificPrefs()
    }

    override fun onDestroyView() {
        dlog(TAG, "onDestroyView")
        audioManager!!.unregisterAudioDeviceCallback(audioDeviceCallback)
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        updateProfileSpecificPrefs()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any): Boolean {
        dlog(TAG, "onPreferenceChange: key=${preference.key} value=$newValue")
        when (preference.key) {
            PREF_ENABLE -> {
                val isChecked = newValue as Boolean
                dlog(TAG, "PREF_ENABLE -> $isChecked")
                dolbyController.dsOn = isChecked
                profilePref.setEnabled(isChecked)
                updateProfileSpecificPrefs()
            }
            PREF_PROFILE -> {
                val profile = newValue.toString().toInt()
                dolbyController.profile = profile
                (preferenceManager.preferenceDataStore as DolbyPreferenceStore).profile = profile
                updateProfileSpecificPrefs()
            }

            PREF_SPK_VIRTUALIZER -> {
                dolbyController.setSpeakerVirtEnabled(newValue as Boolean)
            }

            PREF_HP_VIRTUALIZER -> {
                dolbyController.setHeadphoneVirtEnabled(newValue as Boolean)
            }

            PREF_STEREO_WIDENING -> {
                dolbyController.setStereoWideningAmount(newValue as Int)
            }

            PREF_DIALOGUE -> {
                dolbyController.setDialogueEnhancerEnabled(newValue as Boolean)
            }

            PREF_DIALOGUE_AMOUNT -> {
                dolbyController.setDialogueEnhancerAmount(newValue as Int)
            }

            PREF_BASS -> {
                dolbyController.setBassEnhancerEnabled(newValue as Boolean)
            }

            PREF_VOLUME -> {
                dolbyController.setVolumeLevelerEnabled(newValue as Boolean)
            }

            PREF_IEQ -> {
                dolbyController.setIeqPreset(newValue.toString().toInt())
            }

            else -> return false
        }
        return true
    }

    private fun updateSpeakerState() {
        val devices = audioManager?.getDevicesForAttributes(ATTRIBUTES_MEDIA)
        val device = devices?.firstOrNull()
        isOnSpeaker = (device == null || device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
    }

    private fun updateProfileSpecificPrefs() {
        val unknownRes = getString(R.string.dolby_unknown)
        val headphoneRes = getString(R.string.dolby_connect_headphones)
        val dsOn = dolbyController.dsOn
        val currentProfile = dolbyController.profile

        dlog(
            TAG, "updateProfileSpecificPrefs: dsOn=$dsOn currentProfile=$currentProfile"
                    + " isOnSpeaker=$isOnSpeaker"
        )

        val enable = dsOn && (currentProfile != -1)
        presetPref.setEnabled(enable)
        spkVirtPref.setEnabled(enable)
        ieqPref.setEnabled(enable)
        dialoguePref.setEnabled(enable)
        volumePref.setEnabled(enable)
        dialogueAmountPref.setEnabled(enable)
        bassPref.setEnabled(enable)
        resetPref.setEnabled(enable)
        hpVirtPref.setEnabled(enable && !isOnSpeaker)
        stereoPref.setEnabled(enable && !isOnSpeaker)

        if (!enable) return

        presetPref.summary = dolbyController.getPresetName()

        val ieqValue = dolbyController.getIeqPreset(currentProfile)
        ieqPref.apply {
            if (entryValues.contains(ieqValue.toString())) {
                summary = "%s"
                value = ieqValue.toString()
            } else {
                summary = unknownRes
            }
        }

        dialoguePref.setChecked(dolbyController.getDialogueEnhancerEnabled(currentProfile))
        dialogueAmountPref.setValue(dolbyController.getDialogueEnhancerAmount(currentProfile))

        spkVirtPref.setChecked(dolbyController.getSpeakerVirtEnabled(currentProfile))
        volumePref.setChecked(dolbyController.getVolumeLevelerEnabled(currentProfile))
        bassPref.setChecked(dolbyController.getVolumeLevelerEnabled(currentProfile))

        // below prefs are not enabled on loudspeaker
        if (isOnSpeaker) {
            stereoPref.summary = headphoneRes
            hpVirtPref.summary = headphoneRes
            return
        }

        stereoPref.setValue(dolbyController.getStereoWideningAmount(currentProfile))

        hpVirtPref.apply {
            setChecked(dolbyController.getHeadphoneVirtEnabled(currentProfile))
            summary = null
        }
    }

    companion object {
        private const val TAG = "DolbySettingsFragment"
        private val ATTRIBUTES_MEDIA = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
    }
}
