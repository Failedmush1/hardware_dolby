/*
 * Copyright (C) 2023-24 Paranoid Android
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package co.aospa.dolby

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioManager.AudioPlaybackCallback
import android.os.Handler
import android.util.Log
import androidx.preference.PreferenceManager
import co.aospa.dolby.DolbyConstants.Companion.dlog
import co.aospa.dolby.DolbyConstants.DsParam
import co.aospa.dolby.R

internal class DolbyController private constructor(
    private val context: Context
) {
    @Volatile
    private var dolbyEffect: DolbyAudioEffect? = null
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(context.mainLooper)

    // Restore current profile on every media session
    private val playbackCallback = object : AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val isPlaying = configs.any {
                it.playerState == AudioPlaybackConfiguration.PLAYER_STATE_STARTED
            }
            dlog(TAG, "onPlaybackConfigChanged: isPlaying=$isPlaying")
            if (isPlaying)
                setCurrentProfile()
        }
    }

    // Restore current profile on audio device change
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesAdded")
            setCurrentProfile()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            dlog(TAG, "onAudioDevicesRemoved")
            setCurrentProfile()
        }
    }

    private var registerCallbacks = false
        set(value) {
            if (field == value) return
            field = value
            dlog(TAG, "setRegisterCallbacks($value)")
            if (value) {
                audioManager?.registerAudioPlaybackCallback(playbackCallback, handler)
                audioManager?.registerAudioDeviceCallback(audioDeviceCallback, handler)
            } else {
                audioManager?.unregisterAudioPlaybackCallback(playbackCallback)
                audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
            }
        }

    private fun getSafeEffect(): DolbyAudioEffect? {
        if (dolbyEffect == null || !dolbyEffect!!.hasControl()) {
            try {
                dolbyEffect?.release()
                dolbyEffect = DolbyAudioEffect(EFFECT_PRIORITY, audioSession = 0)
                dlog(TAG, "getSafeEffect: created DolbyAudioEffect instance")
            } catch (e: Exception) {
                Log.w(TAG, "Cannot initialize effect engine yet (Error -3), audioserver busy", e)
                dolbyEffect = null
            }
        }
        return dolbyEffect
    }

    var dsOn: Boolean
        get() {
            val saved = PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(DolbyConstants.PREF_ENABLE, true)
            return try {
                getSafeEffect()?.dsOn ?: saved
            } catch (e: Exception) {
                saved
            }.also {
                dlog(TAG, "getDsOn: $it")
            }
        }
        set(value) {
            dlog(TAG, "setDsOn: $value")
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(DolbyConstants.PREF_ENABLE, value)
                .apply()
            try {
                getSafeEffect()?.dsOn = value
                registerCallbacks = value
                if (value)
                    setCurrentProfile()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to set dsOn: $value", e)
            }
        }

    var profile: Int
        get() =
            try {
                getSafeEffect()?.profile ?: 0
            } catch (e: Exception) {
                0
            }.also {
                dlog(TAG, "getProfile: $it")
            }
        set(value) {
            dlog(TAG, "setProfile: $value")
            try {
                getSafeEffect()?.profile = value
            } catch (e: Exception) {
                Log.w(TAG, "Failed to set profile: $value", e)
            }
        }

    init {
        dlog(TAG, "initialized")
    }

    fun onBootCompleted() {
        dlog(TAG, "onBootCompleted")

        val effect = getSafeEffect()
        if (effect == null) {
            Log.w(TAG, "onBootCompleted: AudioEffect not ready yet")
            return
        }

        // Restore our main settings
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        dsOn = prefs.getBoolean(DolbyConstants.PREF_ENABLE, true)

        context.resources.getStringArray(R.array.dolby_profile_values)
            .map { it.toInt() }
            .forEach { p ->
                try {
                    getSafeEffect()?.resetProfileSpecificSettings(p)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to reset profile specific settings for $p", e)
                }
                restoreSettings(p)
            }

        // Finally restore the current profile.
        setCurrentProfile()
    }

    private fun restoreSettings(profile: Int) {
        dlog(TAG, "restoreSettings(profile=$profile)")
        val prefs = context.getSharedPreferences("profile_$profile", Context.MODE_PRIVATE)
        setPreset(
            prefs.getString(DolbyConstants.PREF_PRESET, getPreset(profile)) ?: "",
            profile
        )
        setIeqPreset(
            (prefs.getString(
                DolbyConstants.PREF_IEQ,
                getIeqPreset(profile).toString()
            ) ?: "0").toInt(),
            profile
        )
        setHeadphoneVirtEnabled(
            prefs.getBoolean(DolbyConstants.PREF_HP_VIRTUALIZER, getHeadphoneVirtEnabled(profile)),
            profile
        )
        setSpeakerVirtEnabled(
            prefs.getBoolean(DolbyConstants.PREF_SPK_VIRTUALIZER, getSpeakerVirtEnabled(profile)),
            profile
        )
        setStereoWideningAmount(
            prefs.getInt(
                DolbyConstants.PREF_STEREO_WIDENING,
                getStereoWideningAmount(profile)
            ),
            profile
        )
        setDialogueEnhancerEnabled(
            prefs.getBoolean(
                DolbyConstants.PREF_DIALOGUE,
                getDialogueEnhancerEnabled(profile)
            ),
            profile
        )
        setDialogueEnhancerAmount(
            prefs.getInt(
                DolbyConstants.PREF_DIALOGUE_AMOUNT,
                getDialogueEnhancerAmount(profile)
            ),
            profile
        )
        setBassEnhancerEnabled(
            prefs.getBoolean(DolbyConstants.PREF_BASS, getBassEnhancerEnabled(profile)),
            profile
        )
        setVolumeLevelerEnabled(
            prefs.getBoolean(DolbyConstants.PREF_VOLUME, getVolumeLevelerEnabled(profile)),
            profile
        )
    }

    private fun checkEffect() {
        getSafeEffect()
    }

    private fun setCurrentProfile() {
        dlog(TAG, "setCurrentProfile")
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        profile = (prefs.getString(DolbyConstants.PREF_PROFILE, "0") ?: "0").toInt()
    }

    fun setDsOnAndPersist(dsOn: Boolean) {
        this.dsOn = dsOn
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(DolbyConstants.PREF_ENABLE, dsOn)
            .apply()
    }

    fun getProfileName(): String? {
        val prof = try { getSafeEffect()?.profile?.toString() ?: "0" } catch (e: Exception) { "0" }
        val profiles = context.resources.getStringArray(R.array.dolby_profile_values)
        val profileIndex = profiles.indexOf(prof)
        dlog(TAG, "getProfileName: profile=$prof index=$profileIndex")
        return if (profileIndex == -1) null else context.resources.getStringArray(
            R.array.dolby_profile_entries
        )[profileIndex]
    }

    fun resetProfileSpecificSettings() {
        dlog(TAG, "resetProfileSpecificSettings")
        try {
            getSafeEffect()?.resetProfileSpecificSettings()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resetProfileSpecificSettings", e)
        }
        context.deleteSharedPreferences("profile_$profile")
    }

    fun getPreset(profile: Int = this.profile): String {
        return try {
            val gains = getSafeEffect()?.getDapParameter(DsParam.GEQ_BAND_GAINS, profile) ?: IntArray(0)
            gains.joinToString(separator = ",").also {
                dlog(TAG, "getPreset: $it")
            }
        } catch (e: Exception) {
            ""
        }
    }

    fun setPreset(value: String, profile: Int = this.profile) {
        dlog(TAG, "setPreset: $value")
        if (value.isEmpty()) return
        try {
            val gains = value.split(",")
                .mapNotNull { it.trim().toIntOrNull() }
                .toIntArray()
            getSafeEffect()?.setDapParameter(DsParam.GEQ_BAND_GAINS, gains, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set preset", e)
        }
    }

    fun getPresetName(): String {
        val presets = context.resources.getStringArray(R.array.dolby_preset_values)
        val presetIndex = presets.indexOf(getPreset())
        return if (presetIndex == -1) {
            "Custom"
        } else {
            context.resources.getStringArray(
                R.array.dolby_preset_entries
            )[presetIndex]
        }
    }

    fun getHeadphoneVirtEnabled(profile: Int = this.profile): Boolean =
        try {
            getSafeEffect()?.getDapParameterBool(DsParam.HEADPHONE_VIRTUALIZER, profile) ?: false
        } catch (e: Exception) {
            false
        }.also {
            dlog(TAG, "getHeadphoneVirtEnabled: $it")
        }

    fun setHeadphoneVirtEnabled(value: Boolean, profile: Int = this.profile) {
        dlog(TAG, "setHeadphoneVirtEnabled: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.HEADPHONE_VIRTUALIZER, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setHeadphoneVirtEnabled", e)
        }
    }

    fun getSpeakerVirtEnabled(profile: Int = this.profile): Boolean =
        try {
            getSafeEffect()?.getDapParameterBool(DsParam.SPEAKER_VIRTUALIZER, profile) ?: false
        } catch (e: Exception) {
            false
        }.also {
            dlog(TAG, "getSpeakerVirtEnabled: $it")
        }

    fun setSpeakerVirtEnabled(value: Boolean, profile: Int = this.profile) {
        dlog(TAG, "setSpeakerVirtEnabled: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.SPEAKER_VIRTUALIZER, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setSpeakerVirtEnabled", e)
        }
    }

    fun getBassEnhancerEnabled(profile: Int = this.profile): Boolean =
        try {
            getSafeEffect()?.getDapParameterBool(DsParam.BASS_ENHANCER_ENABLE, profile) ?: false
        } catch (e: Exception) {
            false
        }.also {
            dlog(TAG, "getBassEnhancerEnabled: $it")
        }

    fun setBassEnhancerEnabled(value: Boolean, profile: Int = this.profile) {
        dlog(TAG, "setBassEnhancerEnabled: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.BASS_ENHANCER_ENABLE, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setBassEnhancerEnabled", e)
        }
    }

    fun getVolumeLevelerEnabled(profile: Int = this.profile): Boolean =
        try {
            getSafeEffect()?.getDapParameterBool(DsParam.VOLUME_LEVELER_ENABLE, profile) ?: false
        } catch (e: Exception) {
            false
        }.also {
            dlog(TAG, "getVolumeLevelerEnabled: $it")
        }

    fun setVolumeLevelerEnabled(value: Boolean, profile: Int = this.profile) {
        dlog(TAG, "setVolumeLevelerEnabled: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.VOLUME_LEVELER_ENABLE, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setVolumeLevelerEnabled", e)
        }
    }

    fun getStereoWideningAmount(profile: Int = this.profile): Int =
        try {
            getSafeEffect()?.getDapParameterInt(DsParam.STEREO_WIDENING_AMOUNT, profile) ?: 0
        } catch (e: Exception) {
            0
        }.also {
            dlog(TAG, "getStereoWideningAmount: $it")
        }

    fun setStereoWideningAmount(value: Int, profile: Int = this.profile) {
        dlog(TAG, "setStereoWideningAmount: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.STEREO_WIDENING_AMOUNT, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setStereoWideningAmount", e)
        }
    }

    fun getDialogueEnhancerEnabled(profile: Int = this.profile): Boolean =
        try {
            getSafeEffect()?.getDapParameterBool(DsParam.DIALOGUE_ENHANCER_ENABLE, profile) ?: false
        } catch (e: Exception) {
            false
        }.also {
            dlog(TAG, "getDialogueEnhancerEnabled: $it")
        }

    fun setDialogueEnhancerEnabled(value: Boolean, profile: Int = this.profile) {
        dlog(TAG, "setDialogueEnhancerEnabled: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.DIALOGUE_ENHANCER_ENABLE, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setDialogueEnhancerEnabled", e)
        }
    }

    fun getDialogueEnhancerAmount(profile: Int = this.profile): Int =
        try {
            getSafeEffect()?.getDapParameterInt(DsParam.DIALOGUE_ENHANCER_AMOUNT, profile) ?: 0
        } catch (e: Exception) {
            0
        }.also {
            dlog(TAG, "getDialogueEnhancerAmount: $it")
        }

    fun setDialogueEnhancerAmount(value: Int, profile: Int = this.profile) {
        dlog(TAG, "setDialogueEnhancerAmount: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.DIALOGUE_ENHANCER_AMOUNT, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setDialogueEnhancerAmount", e)
        }
    }

    fun getIeqPreset(profile: Int = this.profile): Int =
        try {
            getSafeEffect()?.getDapParameterInt(DsParam.IEQ_PRESET, profile) ?: 0
        } catch (e: Exception) {
            0
        }.also {
            dlog(TAG, "getIeqPreset: $it")
        }

    fun setIeqPreset(value: Int, profile: Int = this.profile) {
        dlog(TAG, "setIeqPreset: $value")
        try {
            getSafeEffect()?.setDapParameter(DsParam.IEQ_PRESET, value, profile)
        } catch (e: Exception) {
            Log.w(TAG, "Failed setIeqPreset", e)
        }
    }

    companion object {
        private const val TAG = "DolbyController"
        private const val EFFECT_PRIORITY = 100

        @Volatile
        private var instance: DolbyController? = null

        fun getInstance(context: Context): DolbyController =
            instance ?: synchronized(this) {
                instance ?: DolbyController(context.applicationContext ?: context).also { instance = it }
            }
    }
}
