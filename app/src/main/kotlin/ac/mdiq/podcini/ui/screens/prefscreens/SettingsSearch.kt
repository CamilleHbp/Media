package ac.mdiq.podcini.ui.screens.prefscreens

import ac.mdiq.podcini.R
import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.text.Normalizer

internal var settingsSearchTarget by mutableIntStateOf(0)

internal data class SettingsSearchEntry(val title: Int, val summary: Int, val category: Int, val destination: PFNavKey, val anchor: Int = title, val aliases: Int = 0)

internal fun settingsSearchText(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase(java.util.Locale.ROOT).trim()

internal fun SettingsSearchEntry.matches(context: Context, query: String): Boolean {
    val text = settingsSearchText(context.getString(title) + " " + (if (summary != 0) context.getString(summary) else "") + " " + context.getString(category) + " " + (if (aliases != 0) context.getString(aliases) else ""))
    return settingsSearchText(query).split(Regex("\\s+")).all { it in text }
}

internal val settingsSearchEntries = listOf(
    SettingsSearchEntry(R.string.lyrics_automatic, R.string.lyrics_automatic_summary, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_dont_ask_restricted, R.string.pref_dont_ask_restricted_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_pauseOnHeadsetDisconnect_title, R.string.pref_pauseOnDisconnect_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_unpauseOnHeadsetReconnect_title, R.string.pref_unpauseOnHeadsetReconnect_sum, R.string.playback_pref, PFNav.Playback, R.string.pref_pauseOnHeadsetDisconnect_title),
    SettingsSearchEntry(R.string.pref_unpauseOnBluetoothReconnect_title, R.string.pref_unpauseOnBluetoothReconnect_sum, R.string.playback_pref, PFNav.Playback, R.string.pref_pauseOnHeadsetDisconnect_title),
    SettingsSearchEntry(R.string.use_ring_tone, R.string.use_ring_tone_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.select_ring_tone, R.string.select_ring_tone_sum, R.string.playback_pref, PFNav.Playback, R.string.use_ring_tone),
    SettingsSearchEntry(R.string.disable_ring_tone_on_music, R.string.disable_ring_tone_on_music_sum, R.string.playback_pref, PFNav.Playback, R.string.use_ring_tone),
    SettingsSearchEntry(R.string.preferred_languages, R.string.preferred_languages_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_stream_over_download_title, R.string.pref_stream_over_download_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_stream_cache, R.string.pref_stream_cache_sum, R.string.playback_pref, PFNav.Playback, R.string.pref_stream_over_download_title),
    SettingsSearchEntry(R.string.pref_feed_audio_quality, R.string.pref_audio_quality_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_feed_video_quality, R.string.pref_video_quality_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_low_quality_on_mobile_title, R.string.pref_low_quality_on_mobile_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_playback_video_mode, R.string.pref_playback_video_mode_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_hardware_forward_button_title, R.string.pref_hardware_forward_button_summary, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_hardware_previous_button_title, R.string.pref_hardware_previous_button_summary, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.settings_completion_percent, R.string.settings_completion_percent_summary, R.string.playback_pref, PFNav.Playback, aliases = R.string.ux_search_completion),
    SettingsSearchEntry(R.string.pref_skip_keeps_episodes_title, R.string.pref_skip_keeps_episodes_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.pref_use_adaptive_progress_title, R.string.pref_use_adaptive_progress_sum, R.string.playback_pref, PFNav.Playback),
    SettingsSearchEntry(R.string.settings_theme, 0, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.pref_dynamic_theme_title, R.string.pref_dynamic_theme_message, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.pref_black_theme_title, R.string.pref_black_theme_message, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.show_media_covers, R.string.show_media_covers_summary, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.pref_episode_cover_title, R.string.pref_episode_cover_summary, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.pref_default_page, R.string.pref_default_page_sum, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.navigation_shortcut_title, R.string.navigation_shortcut_hint, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.app_language, R.string.app_language_summary, R.string.archive_appearance, PFNav.Interface),
    SettingsSearchEntry(R.string.pref_use_external_apps, R.string.pref_use_external_app_sum, R.string.archive_providers, PFNav.Providers),
    SettingsSearchEntry(R.string.feed_refresh_title, R.string.feed_refresh_sum, R.string.archive_library_automation, PFNav.Automation),
    SettingsSearchEntry(R.string.pref_fetch_media_size, R.string.pref_fetch_media_size_sum, R.string.archive_library_automation, PFNav.Automation),
    SettingsSearchEntry(R.string.pref_enqueue_downloaded_title, R.string.pref_enqueue_downloaded_summary, R.string.archive_library_automation, PFNav.Automation),
    SettingsSearchEntry(R.string.pref_automatic_download_title, R.string.pref_automatic_download_sum, R.string.archive_library_automation, PFNav.Automation),
    SettingsSearchEntry(R.string.pref_episode_cache_title, R.string.pref_episode_cache_summary, R.string.archive_library_automation, PFNav.Automation, R.string.pref_automatic_download_title),
    SettingsSearchEntry(R.string.pref_episode_cleanup_title, R.string.pref_episode_cleanup_summary, R.string.archive_library_automation, PFNav.Automation, R.string.pref_automatic_download_title),
    SettingsSearchEntry(R.string.pref_automatic_download_on_battery_title, R.string.pref_automatic_download_on_battery_sum, R.string.archive_library_automation, PFNav.Automation, R.string.pref_automatic_download_title),
    SettingsSearchEntry(R.string.pref_watch_storage_title, R.string.pref_watch_storage_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.pref_custom_media_dir_title, 0, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.settings_reset_media_folder, R.string.settings_reset_media_summary, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.settings_delete_after_playback, R.string.pref_auto_delete_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.pref_auto_local_delete_title, R.string.pref_auto_local_delete_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.pref_keeps_important_episodes_title, R.string.pref_keeps_important_episodes_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.pref_metered_network_title, R.string.pref_mobileUpdate_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.pref_proxy_title, R.string.pref_proxy_sum, R.string.archive_storage, PFNav.NetworkStorage),
    SettingsSearchEntry(R.string.synchronization_choose_title, R.string.synchronization_summary_unchoosen, R.string.archive_sync_backup, PFNav.Sync),
    SettingsSearchEntry(R.string.synchronization_sync_changes_title, R.string.synchronization_sync_summary, R.string.archive_sync_backup, PFNav.Sync),
    SettingsSearchEntry(R.string.synchronization_full_sync_title, R.string.synchronization_force_sync_summary, R.string.archive_sync_backup, PFNav.Sync),
    SettingsSearchEntry(R.string.synchronization_logout, 0, R.string.archive_sync_backup, PFNav.Sync),
    SettingsSearchEntry(R.string.combo_export_label, R.string.combo_export_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.combo_import_label, R.string.combo_import_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.pref_backup_on_google_title, R.string.pref_backup_on_google_sum, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.pref_auto_backup_title, R.string.pref_auto_backup_sum, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.pref_auto_backup_interval, 0, R.string.import_export_pref, PFNav.ImportExport, R.string.pref_auto_backup_title),
    SettingsSearchEntry(R.string.pref_auto_backup_limit, 0, R.string.import_export_pref, PFNav.ImportExport, R.string.pref_auto_backup_title),
    SettingsSearchEntry(R.string.pref_auto_backup_folder, 0, R.string.import_export_pref, PFNav.ImportExport, R.string.pref_auto_backup_title),
    SettingsSearchEntry(R.string.import_AP_label, R.string.settings_import_ap_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.import_PA_label, R.string.settings_import_pa_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.opml_export_label, R.string.opml_export_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.opml_import_label, R.string.opml_import_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.progress_export_label, R.string.progress_export_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.progress_import_label, R.string.progress_import_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.html_export_label, R.string.html_export_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.favorites_export_label, R.string.favorites_export_summary, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.file_tags_settings, R.string.file_tags_retro_import, R.string.import_export_pref, PFNav.ImportExport),
    SettingsSearchEntry(R.string.notice_title, R.string.notice_settings_summary, R.string.notification_pref_fragment, PFNav.Notification),
    SettingsSearchEntry(R.string.settings_manage_notifications, R.string.settings_notifications_summary, R.string.notification_pref_fragment, PFNav.Notification),
    SettingsSearchEntry(R.string.pref_show_notification_skip_title, R.string.pref_show_notification_skip_sum, R.string.notification_pref_fragment, PFNav.Notification),
    SettingsSearchEntry(R.string.whats_new, 0, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.pref_contribute, 0, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.app_check_updates, 0, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.podcini_version, R.string.settings_copy_version, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.privacy_policy, R.string.settings_privacy_summary, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.licenses, R.string.licenses_summary, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.online_help, R.string.online_help_sum, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.settings_report_issue, R.string.settings_report_issue_summary, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.settings_upstream_project, R.string.settings_upstream_summary, R.string.about_pref, PFNav.About),
    SettingsSearchEntry(R.string.identifier, R.string.network_identifier_sum, R.string.archive_sync_backup, PFNav.Sync)
)
