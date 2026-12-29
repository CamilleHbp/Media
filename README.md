# Sonobulle

Listen to podcasts and music, watch videos, or play files you already have on your Android device. Your library keeps the collection. The queue is the running order for this listening session.

[Build Sonobulle for Android](docs/BUILDING.md#build-a-release-apk) · [Use Sonobulle in Android Auto](AndroidAuto.md)

## Start listening

1. **Add something to play.** For a podcast, open **Search** to find a show or add its feed URL, then subscribe. For music already on your phone, open **Music**, choose **Add local files** and grant access to the folder.

   <a href="docs/screenshots/add-music.png"><img src="docs/screenshots/add-music-detail.png" width="245" alt="Music library showing Add local files beneath Add your first tracks."></a>

2. **Choose what plays next.** Open an episode and tap **Play** to start now, or **Add to end of queue** to hear it after the current items. Download an episode ahead of time if you’ll be offline.

   <a href="docs/screenshots/episode-queue.png"><img src="docs/screenshots/episode-queue-detail.png" width="245" alt="Episode actions showing Play and Add to end of queue."></a>

3. **Return to the player.** Tap the compact player to open **Now playing**. Skip back to hear a passage again, change the speed or set the sleep timer. Sonobulle remembers where you stopped.

   <a href="docs/screenshots/episode-player.png"><img src="docs/screenshots/episode-player-detail.png" width="245" alt="Now playing controls for skipping, pausing, playback speed and the sleep timer."></a>


## Keep a listening collection

Browse music by artist or album and podcasts by show. Use nested tags for your own categories. To revisit a selection such as short, downloaded episodes, save the filters as a smart playlist. Playing the playlist adds its items to the queue, so you can rearrange tonight’s listening without editing the playlist.

Notes, clips and position marks stay with the item. You can also browse the library and resume playback from Android Auto.

## Move your library

Install a signed update over Podcini.C to keep the library and folder permissions. For a new phone, use **Settings → Backups & exports** and include the library, downloads and clips you want to take. OPML transfers feed subscriptions. The [restore guide](docs/BUILDING.md#restore-into-media) explains how to bring back the full library.

## Project and license

Sonobulle started as a fork of [Podcini.A](https://github.com/XilinJia/Podcini.A) by Xilin Jia and contributors. It is now maintained independently, with its own music and podcast views, smart playlists, nested tags and playback history.

The Android update checker uses the [Apache-licensed updater 1.0.5 source](https://github.com/CamilleHbp/android-updater/tree/v1.0.5).

Sonobulle uses the [GNU General Public License v3](LICENSE). Files inherited from Podcini and earlier projects retain their original copyrights. Xilin Jia and contributors hold copyright in their 2024 additions. See the [contributors](CONTRIBUTORS.md), [component licenses and permissions](Licenses_and_permissions.md), [bundled native libraries](third_party/README.md) and [privacy policy](PrivacyPolicy.md).
