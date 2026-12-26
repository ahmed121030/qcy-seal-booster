package com.ahmed.qcysealbooster.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ahmed.qcysealbooster.BuildConfig
import com.ahmed.qcysealbooster.R
import com.ahmed.qcysealbooster.model.AcousticProfile
import kotlin.math.roundToInt

/**
 * First-run quick-start onboarding, Prominent Notification Disclosure (Google Play policy),
 * Privacy Policy viewer, and Open Source MIT attribution dialogs.
 */
object StudioDialogs {

    fun showWelcomeOnboarding(
        activity: AppCompatActivity,
        currentProfile: AcousticProfile,
        onComplete: (selectedProfile: AcousticProfile, changed: Boolean) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val density = activity.resources.displayMetrics.density
        val pad = (18f * density).roundToInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (10f * density).roundToInt(), pad, (6f * density).roundToInt())
        }

        val intro = TextView(activity).apply {
            text = activity.getString(R.string.onboarding_body)
            textSize = 13.5f
            setLineSpacing(0f, 1.15f)
        }
        root.addView(intro)

        val prompt = TextView(activity).apply {
            text = activity.getString(R.string.onboarding_choose_profile)
            textSize = 13.5f
            setPadding(0, (14f * density).roundToInt(), 0, (6f * density).roundToInt())
        }
        root.addView(prompt)

        val profiles = AcousticProfile.entries
        val radioGroup = RadioGroup(activity)
        profiles.forEachIndexed { idx, profile ->
            val rb = RadioButton(activity).apply {
                id = 10_000 + idx
                text = "${activity.getString(profile.titleRes)} — ${activity.getString(profile.hintRes)}"
                textSize = 12.5f
                setPadding((4f * density).roundToInt(), (6f * density).roundToInt(), 0, (6f * density).roundToInt())
            }
            radioGroup.addView(rb)
            if (profile == currentProfile) {
                radioGroup.check(rb.id)
            }
        }
        root.addView(radioGroup)

        val scroll = ScrollView(activity).apply { addView(root) }

        AlertDialog.Builder(activity)
            .setTitle(R.string.onboarding_title)
            .setView(scroll)
            .setCancelable(true)
            .setPositiveButton(R.string.onboarding_done) { _, _ ->
                val checkedIdx = (radioGroup.checkedRadioButtonId - 10_000).coerceIn(0, profiles.lastIndex)
                val chosen = profiles[checkedIdx]
                onComplete(chosen, chosen != currentProfile)
            }
            .setOnCancelListener {
                onComplete(currentProfile, false)
            }
            .show()
    }

    fun showNotificationDisclosure(
        activity: AppCompatActivity,
        onContinue: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.disclosure_notif_title)
            .setMessage(R.string.disclosure_notif_body)
            .setPositiveButton(R.string.disclosure_notif_continue) { _, _ -> onContinue() }
            .setNegativeButton(R.string.disclosure_notif_skip, null)
            .show()
    }

    fun showPrivacyPolicy(activity: AppCompatActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val policyText = buildString {
            appendLine("${activity.getString(R.string.app_name)} — Privacy Summary")
            appendLine()
            appendLine("1. Local Audio Processing Only")
            appendLine("All equalization, bass enhancement, limiter protection, playback speed, and stereo reverb run locally on your device. This app does not request microphone permission and never records audio.")
            appendLine()
            appendLine("2. Local Music Library & Playlists")
            appendLine("Audio file permission (READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE) is used solely to list your local songs inside your playlists and play them offline with Slowed + Reverb.")
            appendLine()
            appendLine("3. Optional Now-Playing Sync")
            appendLine("If you choose to enable Notification Access, the app inspects active MediaSession notifications locally in memory solely to display track name, artist, and album cover. Notification text and personal messages are never logged, stored, or uploaded.")
            if (BuildConfig.ENABLE_ADS) {
                appendLine()
                appendLine("4. Advertising & Consent (Play Store Edition)")
                appendLine("This edition uses Google AdMob and Google User Messaging Platform (UMP) to display non-intrusive bottom banners and optional user-initiated rewarded passes. AdMob may process Advertising ID and basic device signals per Google's privacy policy and your consent settings.")
            }
            appendLine()
            append("Full Policy URL: ${BuildConfig.PRIVACY_POLICY_URL}")
        }

        AlertDialog.Builder(activity)
            .setTitle(R.string.legal_privacy_policy)
            .setMessage(policyText)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton("Open Web URL") { _, _ ->
                openUrlSafe(activity, BuildConfig.PRIVACY_POLICY_URL)
            }
            .show()
    }

    fun showOpenSourceLicenses(activity: AppCompatActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val notice = buildString {
            appendLine("Liquid Glass Android Library (com.github.QWEA0:liquidglass)")
            appendLine("MIT License")
            appendLine("Copyright (c) 2025-2026 pandadog")
            appendLine()
            appendLine("Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, subject to the above copyright and permission notice.")
            appendLine()
            append("Additional Libraries: AndroidX Core/AppCompat/Lifecycle, Material Components, Kotlin Coroutines" +
                if (BuildConfig.ENABLE_ADS) ", Google Mobile Ads SDK & User Messaging Platform." else ".")
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.legal_licenses)
            .setMessage(notice)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    fun showAdPrivacyUnavailableInfo(activity: AppCompatActivity) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.legal_ad_consent)
            .setMessage(
                "No region-specific GDPR consent form is currently required for your location. " +
                    "You can still manage Advertising ID preferences in Android Settings -> Privacy -> Ads."
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun openUrlSafe(context: Context, url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
        }
    }
}
