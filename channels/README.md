# Harbour channels

A small container that keeps your live TV channels in one place, for [Silo](https://github.com/Silo-Server). It takes your provider's playlist and gives it Sky's numbers and sections, one row for each channel with the others as backup streams, and a TV guide with its gaps filled. Silo then has the channels on every phone, browser and TV that uses it.

Silo asks it for a channel, and it sends Silo straight on to your provider's best stream. If that one won't play, Silo asks again and is sent to the next. No video goes through it, unless you turn on its VPN.

With [the VPN](#the-vpn) on, everything to do with your provider goes through PIA: for Silo, and for any TV with Harbour that uses it. The rest of your network is left alone.

A TV with Harbour [has its channels from Silo](../README.md#live-tv) too, and this does what Silo can't: see [For your TVs](#for-your-tvs).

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
| `TZ` | Your time zone, `Europe/London` unless you change it. It's what days and kick-off times go by. Unraid fills it in for you. |

## Add your channels

On the container's page, under **Playlists**, add your provider's M3U link or Xtream login. Sky numbers, groups and hidden channels are on the same page.

A TV with Harbour 0.29 or older has playlists of its own. To bring them over, before you update it, open **Set up from your phone** in its Settings, save a backup with your provider logins in it under Live TV, and choose that file on the container's page, under **Backup**.

## Add it to Silo

In Silo's admin settings for Live, under **Sources**:

1. **Add source**, **M3U playlist**. Paste the channel list's address from the container's page. Tick **Allow private network addresses**: both the container and the streams it sends Silo to need it.
2. **Add guide source**, with the TV guide's address, and the same box ticked.
3. On the source's own page:
   * **Concurrent streams**: how many of your provider's streams Silo may use. That's what your provider allows, less one if you can spare it: programmes you missed and a channel's other streams go to the TV without Silo.
   * **Channel numbers**: **Use source numbers**.
   * **New channels**: **Add enabled**. Then a channel you add on the container's page appears in Silo by itself. Channels that are there already have to be enabled once.
4. Enable the source, and **Enable live sources** in the Live settings.

Children's profiles see no live TV until you give them a channel collection in Silo.

The guide has pictures of the programmes in it. They're your own guide's or, where it hasn't got any, Sky's.

Silo reads the list every 6 hours and the guide every 12, unless you change that on the source. To see a change sooner, choose **Refresh now** on the source. A channel keeps its place in Silo, with its favourites, when your provider renames it.

## For your TVs

Once Silo has your channels, so does each TV with Harbour that's signed in to it. To give it the rest, open **Set up from your phone** in its Settings, and on that page, under **Live TV** and **Where channels come from**, enter this container's address and PIN. With or without a VPN, it gives the TV:

* what was on in the last week, for playing it again, and what's on where Silo's guide has a gap
* programmes you missed, from your provider's recordings
* a channel's other streams, when the one Silo has won't play or when you want to choose
* sport: the scores, and the channels that may be showing it
* what to suggest
* BBC iPlayer, and everything else your provider sends.

These TVs are listed on the container's page, which can remove one. The first TV to ask for something has it looked up once, and the others get the same answer.

### What you usually watch

The suggestions on a TV can include what whoever's using it tends to have on at that time of day, and programmes they keep coming back to. Silo already keeps a record of what's watched, and it takes a key to read:

1. In Silo, on an administrator's account, make an API key that only has `admin:monitor:read`. It can read that record, and can't change anything.
2. On the container's page, under **Your TVs** and **What you usually watch**, enter Silo's address and the key.

The key stays in the container's folder, isn't shown again and isn't in backups. Each TV is only told about whoever is using it. Without a key, the other suggestions are still there.

When Silo is soon back for a channel, the container takes it that the stream didn't work, and sends it to the next. A TV says when it has had the channel playing, so that coming back to it isn't mistaken for that.

## The VPN

It has a VPN of its own inside it, for [PIA](https://www.privateinternetaccess.com). It needs no other container, no special permissions and no other port, and nothing else on your server goes through it.

1. On the container's page, under **VPN**, enter your PIA username and password, choose where to connect to, tick **Use the VPN** and save. It says when it's connected.
2. That's all for Silo. If it's playing something already, it changes over with the next channel.
3. For each TV with Harbour: open **Set up from your phone** in its Settings, and on that page, under **Live TV** and **Where channels come from**, enter the container's address and PIN, if you haven't already.

What goes through it: your provider's channel list, guide, channels and catch-up, and the pictures of its channels and programmes. What doesn't: BBC iPlayer, which turns VPNs away, Sky's guide and its pictures, scores, and any playlist on your own network.

* **It looks after itself.** It checks that PIA's server is still there. While somebody's watching it notices within about seven seconds if it isn't, and connects to another. It starts with the place you chose, then tries others in the same country, those in a different building first. It never picks another country. Once the place you chose is back, it returns there when nobody's watching.
* **What it's been doing** is on the page, under **VPN**, so there's no need for the log.
* **If the VPN drops, live TV stops** until it's back, and says why. Nothing goes to your provider without it. Not even the name of your provider's server is looked up outside it.
* The video now passes through your server, so it's your server that downloads each channel, and passes it on over your network. When it was tested, the tunnel itself took about 3% of one processor core for an HD channel at 8 Mbit/s.
* It counts as one device with PIA, however many TVs use it.
* Your PIA password is kept in the container's folder and is never shown again. It isn't in backups.

## Sport

A match is often on a channel that isn't in your list: another country's, a club's own, or one your provider sets up just for that match. The container looks for them, by what each channel's guide says, what it's called and what it has shown before.

Besides football it knows rugby union, Super League, Formula 1, cricket, tennis, golf, darts, the NFL, the NBA and the UFC. Scores come from ESPN and the BBC. Neither offers them as a service, so they could stop.

You can give those channels to Silo as well, for every match of the week ahead in the competitions you follow. The container's page says how many there are, under **Sport**. Tick **Give Silo the sport channels** and Silo gets them in groups of their own, **Football**, **Football clubs** and **Football events**. They have no number, so they come after all your other channels. One that has had a match stays for six weeks, and an event for a day.

* Some event channels only get the teams in their name on the day. To have those in time, download the playlist every hour on the container's page, and set the source's **Refresh interval** in Silo to every hour. That's only the channels: your provider's guide is far bigger, and comes about twice a day however often the playlist does. **Refresh** on the container's page fetches both there and then.
* If you turn it off again, Silo may hold on to the longer list, as so many channels went at once. Choose **Apply anyway** on the source.

Where a guide only names the teams in a programme's description, they're added to its title, so searching for a team in Silo finds the match. That's done for every channel.

## Sharing your provider's streams

Silo counts the streams it uses, and keeps to the number you gave it as **Concurrent streams**.

If some TVs use your provider without going through Silo, turn on **Leave TVs that don't go through Silo alone**, under **Silo** on the container's page. Before each channel, the container then asks your provider how many streams are in use, and if they all are, the channel doesn't start, rather than cutting somebody off. It's off to begin with, as it makes changing channel slower, and a provider can be slow to notice that the last channel has stopped. It only works for playlists with a login.

## Good to know

* The two addresses on its page are private. Anyone who has them can use your provider account, so keep them, and the container, off the internet.
* Your provider login is kept in the container's folder and is never shown again. It only leaves in a backup you ask for with logins in it, or as part of a stream's address on its way to Silo.
* If the container can't read your provider, it goes on with the list it has.
* Its own settings are in `channels.json` in that folder, with the ones before them in `channels.json.last`. If a power cut damages the first, it goes back to the second and says so in its log.
* BBC iPlayer channels only work in the UK, need a TV Licence, and may not play in Silo.
* With BBC iPlayer added under **Playlists**, your TVs play the BBC's channels from there, at the numbers they already have, and use none of your provider's streams for them. If iPlayer won't play, they go on to your provider's. 101 is the region you chose for iPlayer. Catch-up is still your provider's. Silo can't record a channel that plays this way, so rewinding one needs your provider's catch-up. Silo's own apps get your provider's stream first, and iPlayer's if that won't do. To have your provider's on a TV, choose it from the channel's streams. Hiding the BBC iPlayer group turns this off.

## Working on it

It's a build of its own: `cd channels`, then `gradle test` or `gradle run`. It shares some code with the TV, which it takes from `tv/src/main/java` as it is, with small stand-ins for the parts of Android that uses, and runs those tests as well as its own. It needs Go for the VPN's tunnel, which is a program of its own in `tunnel`: `go test ./...` there tests it by itself. The tests use a pretend PIA with a real WireGuard server, and never go out to the real one. `gradle run` needs `CONFIG` to be a folder it can write to.

The tunnel is [wireguard-go](https://git.zx2c4.com/wireguard-go/about/) with [gVisor](https://gvisor.dev)'s network stack. How to sign in to PIA, and the certificate its servers are known by, come from [PIA's own scripts](https://github.com/pia-foss/manual-connections).

Where to ask about other sports, and several of the rules for finding them, are from [Tellie](https://github.com/BluneDev/Tellie), which is built on [IMD TV](https://github.com/majorleeevil/imd-tv) (Copyright 2026 Jonathan Whittall). Both are GPL-3.0.
