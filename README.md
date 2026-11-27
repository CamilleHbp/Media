# Media

Collect podcasts, music, video and local files in one Android library. Subscribe to a feed, choose a folder on your device or open media from a supported provider. Your queue controls what plays next.

Media began as a fork of [Podcini.A](https://github.com/XilinJia/Podcini.A) by Xilin Jia and contributors. This project maintains its own library views, nested tags, smart playlists and playback history.

## Library and playback

Browse music by album or artist, or open Podcasts to find a show. Filter a view by tags, download status or duration and save it as a smart playlist. Playing a playlist adds its items to the queue. You can change what plays next without editing the playlist.

Open a downloaded item’s containing folder from the library. Your playback position, notes, clips and position marks stay with the item. Android Auto can browse the library and resume playback. [Android Auto guide](AndroidAuto.md)

![A sample episode with controls to add it to the listening queue.](docs/screenshots/episode-queue.png)

*Add an episode to the queue from its details.*

![Library actions for an episode, including its rating.](docs/screenshots/library-actions.png)

*Open Library actions to change an item’s rating.*

![The compact music player shows Night train by June Bell.](docs/screenshots/now-playing.png)

*The compact player keeps the song title and artist together.*

## Install and back up

Get the Android app from the [download site](https://download.camille.studio). Install a signed update over Podcini.C to keep the existing library and folder permissions. For a move to another device, use the combined export to include the database, preferences, downloads and clips you want to keep. OPML covers subscriptions. [Build and restore guide](docs/BUILDING.md)

## Credits and license

The Android update checker uses the [Apache-licensed updater 1.0.5 source](https://github.com/CamilleHbp/android-updater/tree/v1.0.5).

Media uses the [GNU General Public License v3](LICENSE). Files inherited from Podcini and earlier projects retain their original copyrights. Xilin Jia and contributors hold copyright in their 2024 additions. See the [contributors](CONTRIBUTORS.md), [component licenses and permissions](Licenses_and_permissions.md), [bundled native libraries](third_party/README.md) and [privacy policy](PrivacyPolicy.md).
