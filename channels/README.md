# Harbour channels

A small container that keeps your live TV channels in one place, for [Silo](https://github.com/Silo-Server). It does what Harbour does on a TV: Sky's numbers and sections, one row for each channel with the others as backup streams, and a TV guide with its gaps filled. Silo then has the channels on every phone, browser and TV that uses it.

No video goes through it. Silo asks it for a channel, and it sends Silo straight on to your provider's best stream. If that one won't play, Silo asks again and is sent to the next.

It uses the same code as Harbour on the TV, and changes nothing on your TVs.

## Install it on Unraid

1. In Unraid's terminal, fetch the template:

   ```
   curl -fo /boot/config/plugins/dockerMan/templates-user/my-harbour-channels.xml https://raw.githubusercontent.com/sysmoon14/harbour/main/channels/unraid.xml
   ```

2. Under Docker, choose **Add Container**, pick **harbour-channels** as the template, and apply it.
3. Open its page, `http://<your server>:8771`. The PIN is in the container's log, unless you set one.

Anywhere else:

```
docker run -d --name harbour-channels --restart unless-stopped -p 8771:8771 -v /your/folder:/config ghcr.io/sysmoon14/harbour-channels:latest
```

| Setting | |
| --- | --- |
| `PIN` | The PIN for its page. Without one, it makes one up and writes it in the log. |
| `PORT` | Where it answers, 8771 unless you change it. |
| `PUID`, `PGID` | Who owns its folder: 99 and 100, as on Unraid. |

## Bring your channels over

1. On a TV that has your channels, open **Set up from your phone** in Settings. On its page, under Live TV, save a backup with your provider logins in it.
2. On the container's page, under **Backup**, choose that file.

Everything comes over: playlists, Sky numbers, groups, hidden channels, and streams you chose. You can add a playlist by hand instead, under **Playlists**.

## Add it to Silo

In Silo's admin settings for Live, under **Sources**:

1. **Add source**, **M3U playlist**. Paste the channel list's address from the container's page. Tick **Allow private network addresses**: both the container and the streams it sends Silo to need it.
2. **Add guide source**, with the TV guide's address, and the same box ticked.
3. On the source's own page:
   * **Concurrent streams**: how many of your provider's streams Silo may use. While some TVs still play straight from the provider, leave one for them.
   * **Channel numbers**: **Use source numbers**.
   * **New channels**: **Add enabled**. Then a channel you add on the container's page appears in Silo by itself. Channels that are there already have to be enabled once.
4. Enable the source, and **Enable live sources** in the Live settings.

Children's profiles see no live TV until you give them a channel collection in Silo.

Silo reads the list every 6 hours and the guide every 12. To see a change sooner, choose **Refresh now** on the source. A channel keeps its place in Silo, with its favourites, when your provider renames it.

## Sharing your provider's streams

Before it sends Silo to a stream, the container asks your provider how many are in use. If they all are, Silo says so rather than cutting somebody off. This only works for playlists with a login. Once every TV plays through Silo, turn it off under **Silo**: Silo counts its own.

## Good to know

* The two addresses on its page are private. Anyone who has them can use your provider account, so keep them, and the container, off the internet.
* Your provider login is kept in the container's folder and is never shown again. It only leaves in a backup you ask for with logins in it, or as part of a stream's address on its way to Silo.
* If the container can't read your provider, it goes on with the list it has.
* BBC iPlayer channels only work in the UK, need a TV Licence, and may not play in Silo.

## Working on it

It's a build of its own: `cd channels`, then `gradle test` or `gradle run`. It takes the TV's code from `tv/src/main/java` as it is, with small stand-ins for the parts of Android that uses, and runs the TV's own tests as well as its own. `gradle run` needs `CONFIG` to be a folder it can write to.
