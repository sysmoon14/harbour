# Harbour channels

A small container that keeps your live TV channels in one place, for [Silo](https://github.com/Silo-Server). It does what Harbour does on a TV: Sky's numbers and sections, one row for each channel with the others as backup streams, and a TV guide with its gaps filled. Silo then has the channels on every phone, browser and TV that uses it.

Silo asks it for a channel, and it sends Silo straight on to your provider's best stream. If that one won't play, Silo asks again and is sent to the next. No video goes through it, unless you turn on its VPN.

With [the VPN](#the-vpn) on, everything to do with your provider goes through PIA: for Silo, and for any TV with Harbour that you point at it. The rest of your network is left alone.

A TV with Harbour can [have its channels from Silo](../README.md#channels-from-silo) too, and then this does what Silo can't: see [For your TVs](#for-your-tvs).

It uses the same code as Harbour on the TV, and changes nothing on your TVs.

## Install it on Unraid

1. In Unraid's terminal, fetch the template:

   ```
   curl -fo /boot/config/plugins/dockerMan/templates-user/my-harbour-channels.xml https://raw.githubusercontent.com/sysmoon14/harbour/main/channels/unraid.xml
   ```

2. Under Docker, choose **Add Container**, pick **harbour-channels** as the template, and apply it.
3. Open its page, `http://<your server>:8771`. It asks you to choose a PIN, which other phones and computers need to open it, and so does a TV that's to use it. Change it there whenever you like, under **PIN**.

Anywhere else:

```
docker run -d --name harbour-channels --restart unless-stopped -p 8771:8771 -v /your/folder:/config ghcr.io/sysmoon14/harbour-channels:latest
```

| Setting | |
| --- | --- |
| `PIN` | The PIN for its page, if you'd rather set it here than choose it there. It's also the way back in if you've forgotten yours. |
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

The guide has pictures of the programmes in it. They're your own guide's or, where it hasn't got any, Sky's.

Silo reads the list every 6 hours and the guide every 12, unless you change that on the source. To see a change sooner, choose **Refresh now** on the source. A channel keeps its place in Silo, with its favourites, when your provider renames it.

## For your TVs

Once Silo has your channels, each TV with Harbour can have them from there: open **Set up from your phone** in its Settings, and on that page, under **Live TV** and **Where channels come from**, choose **Take channels from Silo**. Then enter this container's address and PIN there as well. With or without a VPN, it gives the TV:

* what was on in the last week, for playing it again, and what's on where Silo's guide has a gap
* programmes you missed, from your provider's recordings
* a channel's other streams, when the one Silo has won't play or when you want to choose
* BBC iPlayer
* channels that may be showing a match, and everything else your provider sends.

These TVs are listed on the container's page, which can remove one. A TV with an older Harbour, or with playlists of its own, goes on as before.

When Silo is soon back for a channel, the container takes it that the stream didn't work, and sends it to the next. A TV says when it has had the channel playing, so that coming back to it isn't mistaken for that.

## The VPN

It has a VPN of its own inside it, for [PIA](https://www.privateinternetaccess.com). It needs no other container, no special permissions and no other port, and nothing else on your server goes through it.

1. On the container's page, under **VPN**, enter your PIA username and password, choose where to connect to, tick **Use the VPN** and save. It says when it's connected.
2. That's all for Silo. If it's playing something already, it changes over with the next channel.
3. For each TV with Harbour: open **Set up from your phone** in its Settings, and on that page, under **Live TV** and **VPN**, enter the container's address and PIN. The TV keeps its own channels, guide and favourites, and only its live TV goes through the container. The container's page lists the TVs, and can remove one.

What goes through it: your provider's channel list, guide, channels and catch-up, and the pictures of its channels and programmes. What doesn't: BBC iPlayer, which turns VPNs away, Sky's guide and its pictures, football scores, and any playlist on your own network.

* **It looks after itself.** It checks that PIA's server is still there. While somebody's watching it notices within about seven seconds if it isn't, and connects to another. It starts with the place you chose, then tries others in the same country, those in a different building first. It never picks another country. Once the place you chose is back, it returns there when nobody's watching.
* **What it's been doing** is on the page, under **VPN**, so there's no need for the log.
* **If the VPN drops, live TV stops** until it's back, and says why. Nothing goes to your provider without it. Not even the name of your provider's server is looked up outside it.
* The video now passes through your server, so it's your server that downloads each channel, and passes it on over your network. When it was tested, the tunnel itself took about 3% of one processor core for an HD channel at 8 Mbit/s.
* It counts as one device with PIA, however many TVs use it.
* Your PIA password is kept in the container's folder and is never shown again. It isn't in backups.

## Football

A match is often on a channel that isn't in your list: another country's, a club's own, or one your provider sets up just for that match. The container looks for them the way Harbour's Football page does, for every match of the week ahead in the competitions you follow.

Its page says how many there are, under **Football**. Tick **Give Silo the football channels** and Silo gets them in groups of their own, **Football**, **Football clubs** and **Football events**. They have no number, so they come after all your other channels. One that has had a match stays for six weeks, and an event for a day.

* Some event channels only get the teams in their name on the day. To have those in time, download the playlist every hour on the container's page, and set the source's **Refresh interval** in Silo to every hour.
* If you turn it off again, Silo may hold on to the longer list, as so many channels went at once. Choose **Apply anyway** on the source.

Where a guide only names the teams in a programme's description, they're added to its title, so searching for a team in Silo finds the match. That's done for every channel.

## Sharing your provider's streams

Before it sends Silo to a stream, the container asks your provider how many are in use. If they all are, Silo says so rather than cutting somebody off. This only works for playlists with a login. Once every TV plays through Silo, turn it off under **Silo**: Silo counts its own.

## Good to know

* The two addresses on its page are private. Anyone who has them can use your provider account, so keep them, and the container, off the internet.
* Your provider login is kept in the container's folder and is never shown again. It only leaves in a backup you ask for with logins in it, or as part of a stream's address on its way to Silo.
* If the container can't read your provider, it goes on with the list it has.
* Its own settings are in `channels.json` in that folder, with the ones before them in `channels.json.last`. If a power cut damages the first, it goes back to the second and says so in its log.
* BBC iPlayer channels only work in the UK, need a TV Licence, and may not play in Silo.

## Working on it

It's a build of its own: `cd channels`, then `gradle test` or `gradle run`. It takes the TV's code from `tv/src/main/java` as it is, with small stand-ins for the parts of Android that uses, and runs the TV's own tests as well as its own. It needs Go for the VPN's tunnel, which is a program of its own in `tunnel`: `go test ./...` there tests it by itself. The tests use a pretend PIA with a real WireGuard server, and never go out to the real one. `gradle run` needs `CONFIG` to be a folder it can write to.

The tunnel is [wireguard-go](https://git.zx2c4.com/wireguard-go/about/) with [gVisor](https://gvisor.dev)'s network stack. How to sign in to PIA, and the certificate its servers are known by, come from [PIA's own scripts](https://github.com/pia-foss/manual-connections).
