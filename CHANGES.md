# Changes

## 0.36.0: A new search, and steadier

**Search**

- Each kind of thing has a row of its own that goes along for as long as there are results: films and shows, channels, apps, games, songs, artists, albums, playlists, radio and what's on TV. Music used to stop at five.
- The letters make way once you go along a row, so it has the whole screen. The top says what you typed, what you're on and what the buttons do.
- Each row says how many there are. More films and music are fetched as you get near the end.
- Your recent searches are there before you type, for each person. Hold OK on one to take it off.
- More people are found, and an artist has up to 50 top songs instead of 10. On a child's profile, a collection of more than 100 titles now goes on past them.

**Films & shows**

- If Android closes a paused film to make room for another app, coming back carries on from where you were, as the right person.
- Subtitles that won't load leave the ones you had, and the menu no longer says they're on.
- A sleep timer that runs out between two episodes stops the next one. Before, it was forgotten.

**Live TV**

- A stream is no longer marked as bad for being slow when you chose its channel while it was still starting behind the card.
- **Choose its stream** says when a channel has no others, or when they can't be had. OK on "One moment" no longer forgets the stream you'd picked.
- The provider's own lists say when they can't be had just now, instead of "Nothing here yet".

**Music**

- If the TV's sound stops working for a moment, Harbour tries again by itself.
- Playing something in another room no longer quietens this one. If what you asked for doesn't start, what was playing is heard again.
- Back while moving a song puts it back where it was.

**Everywhere**

- Silo saying no once, as it can while it restarts, no longer signs the TV out. It takes three times, at least twenty seconds apart.
- On a TV with little free space, Harbour no longer fetches aerials over and over. It keeps as many as fit.
- A picture that came as an error page by mistake is fetched again, instead of staying blank for good.
- **Browse everything** keeps trying, less often each time, when Silo stops answering part way, and says so.
- Home ends Android's screensaver. Before, the home screen could open behind it.
- The room's controls come back within seconds of the TV waking. It could take a minute and a half.
- Turning HDR on or off no longer starts the home screen again.
- The menus use less memory once search is closed, and a few things no longer redraw all the time.
- On Android 12 and later, Harbour no longer stops when a film or channel asks about the TV's refresh rate.
- Cards on the home screen say what holding OK is for, until somebody has done it three times. Search, collections and **Browse everything** always say so.
- TalkBack and other screen readers are told what the highlight is on, in the menus, the room's controls, the speakers and the player. See [Settings and updates](README.md#settings-and-updates).

**Setting up from your phone**

- Addresses don't need `http://` in front.
- Ticking two cameras quickly keeps both, and a mistake in a form no longer says "Couldn't connect".

**Games**

- Opening the menu lets go of any key held on a keyboard, so it isn't stuck down on the PC.
- The Guide button still reaches the game after the home screen has restarted.

## Harbour channels: a guide twice a day, and streams let go

Update the container for these. Some also come with 0.36.0 on TVs that have their own channels.

- Downloading the playlist every hour no longer downloads the whole guide each time. The guide comes about twice a day, and **Refresh** on the container's page fetches both.
- A TV that's unplugged or drops off the network gives up its stream within about a minute, instead of a quarter of an hour. Pausing isn't affected.
- There's a new `TZ` setting, `Europe/London` unless you change it, so days and kick-off times are right in summer.
- Catch-up from a playlist goes by your provider's own clock.
- Programmes whose guide doesn't say when they end now show up.
- A slow provider or Silo no longer holds things up past the time it's given.
- Goal alerts try again within minutes if the first look fails.
- One favourite that Silo won't take no longer holds up the others.
- A download that breaks off no longer replaces a good guide, or Sky's channel numbers.

## 0.35.2: 4K channels start without stopping

- A 4K channel from Silo no longer plays for ten seconds, stops and starts again. Your provider can send the start of one faster than Silo can hold it, and then Silo hangs up. Harbour now asks for it again straight away, usually before there's a picture.

## Harbour channels: changing channel without asking first

Only the container has to be updated.

- The container no longer asks your provider whether a stream is free before each channel. That could hold a channel up for three seconds and then refuse it, as a provider can be slow to notice that you've left the last one. Silo still keeps to its own limit.
- If you have TVs that don't go through Silo, turn on **Leave TVs that don't go through Silo alone**, under **Silo** on the container's page. It's off after this update, even if you had it on.
- With it on, the log says how many streams your provider counted when it refuses a channel.

## Harbour channels: the BBC from iPlayer first

Only the container has to be updated.

- If you've added BBC iPlayer to the container, TVs now play the BBC's channels from there first, at their usual numbers, and go on to your provider's if it won't play. Before, 101 was always your provider's.
- That uses none of your provider's streams. 101 is the region you chose for iPlayer.
- Silo can't record a channel that plays this way, so rewinding one needs your provider's catch-up. To go back to your provider's, choose it from the channel's streams.

## 0.35.1: A channel you ask for ends the screensaver

- Putting a channel on from Home Assistant or a `harbour://` link works while the TV's screensaver is up. Before, it waited out of sight until somebody pressed a button.
- A child's profile no longer says that a new version is ready in settings, which they can't open. It waits for a grown-up's profile.

## 0.35.0: Small fixes

**Films & shows**

- A show's specials are no longer counted as one of its series.
- Subtitles don't say the same country twice, as in "Portuguese (Brazil) · Brazilian".

**Live TV**

- What a programme is about no longer stops in the middle of a word when it's too long for Silo's guide.

**A child's screen**

- The time and the weather can be read over a pale picture. Each picture is fetched again the first time it's needed after this update.

**Updating**

- Harbour says that it closes to update, and then comes back.

**Music**

- The speakers' list no longer lets what's behind it show through.

## 0.34.0: Radio from any music

**Music**

- Hold OK on a song, album, artist or playlist to play its radio: similar songs, chosen by Music Assistant, that go on until you stop them. It's there for the song that's playing too.
- Or view the radio first. Play has the songs you can see, and **Endless** has one that doesn't stop.

## 0.33.0: Your channels' own logos, over the picture

**Live TV**

- Channels you've made in Silo show their on-screen logo while you watch, in the corner and at the size and opacity you've set there. It comes and goes as Silo says, and stays off the titles and credits if you've asked for that.

## 0.32.0: Rewind from Silo, collections, and rows in your own order

**Live TV**

- Silo records the channel you're on once you've been there ten seconds, so you can pause and rewind on any channel, not only those with catch-up. It goes back to when you got there, up to the limit set in Silo.
- The bar shows how far back you can go. What Silo has recorded is solid, your provider's catch-up is fainter, and there's a mark where one changes to the other. When you're behind, it shows where live is too.
- Left and right skip while it's paused, as well as when you're behind.
- Silo counts the recording as a second stream for that TV. If you limit streams in Silo and that gets in the way, there's a switch under **Live TV** in settings.
- The channel collections you've made in Silo are groups in the guide, and have rows on the home screen.

**Home screen**

- **Rows on the home screen**, in settings, lets each person move, hide and bring back the rows on any tab.
- Changes to Silo's own rows are saved in Silo, so they're the same wherever that person watches. The rest are kept on the TV.

## 0.31.0: Live TV from Silo, other sports, and better suggestions

There was no 0.30.0: what was going to be in it is here.

**Before you update**, live TV on the TV now needs Silo. Harbour no longer has playlists of its own, so if yours are only on the TV, move them to the [Harbour channels](channels/README.md) container first and add that to Silo. Update the container before the TVs.

**Channels**

- They come from Silo, with its numbers and its order, and each person's favourites are the same here as there. The ones on this TV are handed to Silo the first time.
- The guide is Silo's too, up to two weeks ahead, with pictures for the next two days. What a programme is about appears a moment after you stop on it.
- Channels you've made in Silo from your own films and shows are in the guide with the rest. They start at the point they've got to, and go on to the next thing by themselves.
- Channels play through Silo, just as your provider sends them if the TV can play that. In tests the next channel was ready in under half a second. Two TVs on the same channel only use one of your provider's streams.
- A child has the channels that Silo gives their profile, and none until it does. The phone page says which children that is.
- The TV no longer downloads a playlist or a guide, or looks for matches itself, so it has much less to do. Playlists, Sky numbers, choosing groups, backups and following another TV have gone from its page. The container has those that are still needed.

**With Harbour channels as well**

Enter the container's address and PIN on the phone page, under **Live TV** and **Where channels come from**. It does what Silo can't: programmes you missed, a channel's other streams, BBC iPlayer, what's on where Silo's guide has a gap, sport, suggestions, and everything else your provider has. If a TV already goes through the container's VPN, it still never goes without.

**Sport**

- **Football** is now **Sport**, and has rugby union, Super League, Formula 1, cricket, tennis, golf, darts, the NFL, the NBA and the UFC as well. They're off until you tick them on the phone page.
- The container finds who's showing a match, and does it better: it knows more names for each competition and team, and is harder to fool with a highlights show or a replay.
- Scores are looked up once, by the container, for every TV.

**Suggestions**

- **Popular now** is now **On now for you**, and each card says why it's there: something you follow, what you often watch, your usual channel at this time, a premiere, a well-rated film that has only just started, or a channel most people have on.
- What you usually watch comes from Silo's own record. The container needs a key to read that, and its page says how to make one.
- It leaves out anything that's nearly over, and channels that haven't been working.

**Watching**

- A picture that freezes while the sound carries on is noticed after six seconds, and the channel starts again.
- Some standard-definition channels were squashed. They have their proper shape now.
- Programmes you missed no longer start an hour out with providers whose clock isn't where they say it is, and work with those that want to be asked another way.
- A channel that Silo is slow to get says it's still waiting, and you don't sit through the same wait twice.
- Coming straight back to a channel no longer counts against the stream it was on, if the TV had it playing.

Several of these came from [Tellie](https://github.com/BluneDev/Tellie), another free player for Android TV.

**Behind the menus**

- The picture is never one left over from another film. A film with none chosen yet opens with the one from its page.

**Trailers**

- Trailers from YouTube should play smoothly. YouTube was sending them in a form many TVs can't keep up with, so Harbour now asks for one that every TV is built to play, at up to 720p.
- They no longer come with YouTube's automatic subtitles.

**Searching for music**

- Songs, artists and albums come up as soon as they're found. They used to wait for playlists, which Spotify can take four seconds or more over.
- Playlists have a row of their own, under your films. They're looked for about a second after you stop typing, so a long name no longer has several searches queueing up.
- Everything in your Music Assistant library that matches is there almost at once. It used to be only the last 40 things you'd played, and 40 each of your playlists and albums.
- While anything is still being looked for, the screen says **Still searching**, and which part of it that is. If nothing is found, or Music Assistant isn't answering, it says that instead.
- Each row of music has its place from the start, so nothing moves under the highlight when the rest arrives.
- Saying "play" and the exact name of a song, artist or album no longer waits for playlists either.

**Opening a playlist**

- A long one that isn't yours has up to a minute to load, and says it's still loading. It used to give up after 12 to 15 seconds with **Music Assistant isn't answering**.
- If you go back before it's here and open it again, it isn't asked for twice.

**Two people on one profile**

- Looking for the second person's music no longer holds up a film's page.

**Artists**

- One from your library is looked up once when you open it, instead of twice.

## 0.29.0: Catch me up, what was just said, and answers about the story

These come from Silo, which calls them **Understory**, and stay hidden until you turn them on there. You need Silo 0.24 or later. In Silo, go to **Admin**, **AI Services**, and turn on **Understory**. That's all it takes to have what was just said. For the other two, choose a text provider on the same page, and turn on **Understory** for each library you want them for. That provider is sent subtitles and your questions, and may charge for it.

**While you watch**

- Pause, and the last few lines anybody spoke are beside the title. They're straight from the subtitles, with no AI. Left goes back to hear them again. They stay away while subtitles are on.
- **Ask about the story**, under Down, answers a question while the film waits. Say it or spell it out. The answer goes no further than you've got to.
- **Catch me up** is there as well: this episode so far, and the ones before it.
- **Just said on the pause screen**, in the TV's settings and on the phone page, turns the first of those off on that TV.

**A title's page**

- **Catch me up**, next to Resume, goes over the episodes before this one, or how the last series ended if you're starting a new one, and then this one as far as you've got. Each skin has its own layout for it.
- Nothing is written until somebody asks for it. The first time can take a minute, and then Silo keeps it.

**A child's profile**

- What was just said and **Catch me up** are there. Asking questions isn't.

**Films and shows**

- **From the beginning**, **From the start** and **Check again** have their own arrow back. They'd been drawn with the one that means repeat.
- If a film is started for somebody else while one is on, from Silo's phone app for example, all of the player changes to that person's look. Some of it used to stay in the last person's colours.

**Music**

- When you stop the music, **Play from** says that account isn't in use straight away. It could go on saying **Playing here** for a moment.

## 0.28.1: Films, trailers and games open again

**Films, trailers and games**

- They open again, in every skin. Since 0.26.0, each one closed as soon as it started.

**Gallery**

- Going up or down to another row, the card you land on opens with its whole picture. Before, there was a slice of it in an empty box for a moment, until the rest came.
- The rows above and below have their pictures fetched before you get to them, and so does the one after that. What you're on always comes first.
- If a picture is slow to come, its card stays tall until it's here, and then opens.

**Focus**

- The row above and the one below have their pictures ready too, for the card you'd come to in each.

**The TV guide**

- In Gallery, each programme's picture fades in as it comes. They used to wait for the next button you pressed, or the next minute, and then all appear together.
- The next few channels down and the next half an hour are fetched early, so there's less to wait for as you move.
- In Focus, the large picture no longer waits for another press either.

**Films & shows**

- If you open one series of a show, its page stays on that series and plays that one. If Silo's answers came in the wrong order, it could move to whichever series you were part way through.

## 0.28.0: Carry on joins Films & shows, trailers in Harbour, and a VPN that looks after itself

**Films & shows**

- **Carry on** is now the first row of **Films & shows**, in every skin, and no longer a tab of its own. Press down for the rest.
- With nothing to carry on with, the first of Silo's rows takes its place.

**Trailers**

- A trailer or an extra that's on YouTube now plays in Harbour. It used to open the YouTube app, which could ask you to sign in.
- It has the controls a film has: OK pauses, left and right skip, and Back returns to the page you were on.
- If YouTube won't let a trailer play outside its own app, the **Trailer** button tries the film's others. If none will play, it says so.

**Live TV**

- Focus and Gallery show a picture from each programme whether or not you use **Sky numbers**. Before, you'd only have seen the channel's logo.
- Your own guide's pictures come first. Where it hasn't got any, Sky's are used on UK channels, for today and the two days after.
- They arrive soon after the update. Before, a TV that already had its guide could wait a day for them.
- If the VPN or your server is away for a while, a channel that's on goes on trying for ten minutes, and starts again by itself. It used to give up after about half a minute.

**The Harbour channels container** (update it on your server as well)

- The VPN connects again faster, and in more cases. If the place you chose isn't answering, it uses another in the same country until it's back.
- Its page shows what the VPN has been doing, and you can choose the page's PIN there.
- The guide it gives Silo has the programmes' pictures. Your provider's own go through the VPN when that's on.

**Music**

- The rewind and fast-forward buttons on the remote change songs, wherever you are in Harbour and over the screensaver. Before, only next and previous buttons did, and many TV remotes have neither.
- Press a few times to go past several songs. In other apps the buttons do it too, unless the app uses them itself.
- With a channel playing in the corner, they leave the music it paused alone.
- Going back to a playlist, album or artist you've opened shows its songs straight away. If it has been more than a minute, Harbour checks for changes while you look, and the highlight stays on the song it was on.
- Going down a long list takes much less work for the TV, so it keeps up better. The small covers in it are fetched small, and only once each.
- A long playlist no longer stops early when some of its songs can't be played.
- The first time you open a playlist it still takes a second or two, while Music Assistant fetches it from Spotify.

**Skins**

- **Focus**: apps are in a grid, five across, so you can see them all at once.
- **Gallery**: whatever you're on has a bright ring and a glow round it.
- **Gallery**: a card opens out from the picture it already had. Before, it changed from a poster to another picture as it opened.
- **Today** has gone. A TV that was using it goes back to **Harbour**.

## 0.27.0: Live TV through a VPN, and nothing else

- Live TV can go through your VPN while the rest of the TV carries on as normal. The VPN is in the Harbour channels container on your server, so there's no VPN app on the TV to get in the way of Silo, your PC or Home Assistant. It works with PIA.
- To set it up, update the container, then enter your PIA login under **VPN** on its page. On each TV's live TV page, also under **VPN**, enter the container's address and PIN.
- Silo's live TV goes through it too, with nothing to change in Silo.
- If the VPN drops, live TV stops and says so until it's back. It never goes to your provider without it.
- BBC iPlayer still goes straight there, as the BBC turns VPNs away.
- **Set up from your phone** shows the right address when the TV has a VPN app on. It could show the VPN's own, which no phone can reach.

## 0.26.0: Three new layouts, pictures in the guide, and a song's page to leave up

**Skins**

**Skin**, in the settings, now gives Harbour another layout altogether. Left and right go through them, and each is on at once. Everything you can do in one, you can do in the others.

- **Harbour** is the one you know, and nothing about it has changed.
- **Focus** shows one large picture at a time. Everything else is black, lit by the picture's own colours.
- **Gallery** is tall posters in rows, and the one you're on opens out. Your tabs, search and settings are down the left.
- **Today** is a board of tiles: something to carry on with, what's on now, and the room. It's pale by day, and dark once the sun has set.
- The home screen, the TV guide, a title's page and the room's controls each have a new layout in all three. Other pages keep theirs, with the skin's colours and lettering.
- In the new ones, a channel you stop on plays inside its own picture. OK makes it full screen.
- Each TV has its own skin, and it goes along when you set up another TV from this one. A child's profile keeps its own look.

**Pictures in the guide**

- The new skins show a picture from each programme, in the guide and on the channels' cards.
- They come from your own guide if it has them. If it doesn't, and you use **Sky numbers**, they come from Sky, for today and tomorrow.
- They arrive the next time the guide is fetched. Until then, and for a programme that hasn't got one, you see the channel's logo.

**Music**

- The picture of the artist changes every 20 seconds while a song plays, when Music Assistant has more than one of them. Each song starts with a different one.
- The pictures move slowly, so there's something to look at even when there's only one. They stay still when the music is paused, and while you're looking at what's next or the speakers. If you've turned animations off on the TV, they don't move.
- Leave a song's page open and it stays up for as long as the music plays. The screensaver used to take over after 3 minutes, and still does from anywhere else, or once the music is paused or over.
- While it's left alone the hints go, and the words move about a little so that nothing marks the screen. If more than one of you uses Harbour, it asks who's watching when somebody leaves the page.
- If a picture can't be fetched, the next one is used. Before, a landscape took its place.
- **Play from** says **Playing here** beside an account that's playing on this TV. Before, it said **Not in use**.

## 0.25.1: Small fixes to music, from trying it on a TV

- Choosing a song from a playlist plays the rest of it in order. If you'd used Shuffle before, it stayed shuffled.
- Choosing another song from the playlist that's already on opens the song's page, as it does the rest of the time.
- The time at the top is easier to read over a bright picture.
- The hint for moving or removing a song in **What's next** shows the button properly.

## 0.25.0: Two Spotify accounts, album pages, and a queue you can change

**Skipping**

- Skip through a few songs quickly and Harbour goes straight to the one you stop at. Before, it could catch up with the songs in between and leave you on the wrong one.
- Each song's name shows as you pass it, and nothing plays until you've stopped.
- Going back starts the song again if you're more than a few seconds in, and goes to the one before if you aren't.

**What's next**

- Hold OK on a song to play it next, move it, put it at the end, or take it out.
- Press up from the songs to shuffle, repeat, or clear what's next.
- Hold OK on what's playing to go to its album or artist.

**Pictures behind the music**

- The artist is now behind the song that's playing, and behind the pages for albums and artists. The pictures come from Music Assistant, at their full size.
- Music Assistant finds pictures for artists in your library. With anyone else, the colours of the album's cover are there instead.

**Two people on one profile**

- Sign more than one person in to Music Assistant under the same profile, on the phone page. The **Music** tab then has a row of playlists and a row of albums for each of them. The first row is what either of them played last.
- Something plays from the account of whoever's row it's in. To use the other account, open it and choose whose, or hold OK on it. That works for private playlists too, for the first 100 songs.
- If that account is already playing in another room, Harbour says so before it starts, and offers the other account if that's free.
- It knows about a phone too, for an account that's in Home Assistant through SpotifyPlus or Spotify.
- If Music Assistant can't tell whose account is whose, the phone page and **Music** under the gear say what to change.

Each person needs a user of their own in Music Assistant, and to be the owner of their own Spotify in it. The README has the steps.

**Albums, artists and playlists**

- OK on an album, playlist or artist now opens it, with its songs. OK again plays it. The remote's Play button still plays it straight away.
- OK on a song plays from there on.
- An artist has their top songs and their albums, newest first.
- Hold OK on a song to play it next, put it on the end, or go to its album or artist.

## 0.24.0: Music, and steadier live TV

**Music**

This needs [Music Assistant](https://www.music-assistant.io) 2.11 or later, with your Spotify added to it. Sign each person in under **Music** on the phone page.

- The TV is now a speaker, on its own or in time with others around the house.
- There's a **Music** tab with what you played last, your playlists and your albums.
- What's playing sits in the top corner. Press up to it: OK opens it, with what's next and the speakers. Back stops it.
- Pick which rooms play, and how loud each one is.
- Hold OK on something to shuffle it, play it next, or put it on the end.
- Search finds music. You can also say "play" and a name, and which room to play it in.
- The screensaver shows the song, and the TV stays on while it plays.
- A film, live TV or a game pauses the music. Play carries on from the same place.
- Hold Home for what's playing anywhere in the house.
- With Spotify Connect turned on in Music Assistant, the TV is also in Spotify's list of devices on your phone.
- A child's profile has no music of its own.

**Live TV**

- **Match the screen** sets the TV's refresh rate to the channel's own, so football and anything else that moves a lot is smoother. Hold OK while you're watching to turn it on for that channel. The screen goes dark for a moment as it changes, so it's off to begin with, and waits until you've been there for a few seconds.
- A channel that loses its connection keeps its last picture while Harbour asks for it again, for about a minute. It used to give up and go back to the menus.
- Pause until after a programme has finished and you still carry on from where you were.
- The channel buttons go on from the channel you're watching, wherever you'd got to in the guide.
- A channel you've picked with Up or Down stays on the screen while the one that's playing has trouble.
- Leave the guide open with a channel in its corner, and the channel fills the screen after three minutes. It used to stop.
- Pressing a channel button again before there's a picture no longer shows the menus' background.
- In the corner, choosing another stream leaves the channel where it is, and **It stopped** goes once it's back.
- Catch-up is asked of whichever copy of a channel still has the programme, and isn't offered where it couldn't play.

**The TV guide and reminders**

- One mistake in your provider's guide no longer leaves every channel after it with nothing listed.
- A playlist that names its own guide has it used.
- If your provider's list is suddenly much shorter, Harbour keeps the old one until it has been that way for a day. It was half an hour.
- Channels filled in from Sky no longer run out of listings when your playlists are only refreshed every few days.
- Removing one of two playlists with the same guide leaves the other its listings.
- A reminder goes with its programme when that moves by up to three hours. One that's due just as Harbour starts is shown.
- A highlight on something later in the guide stays there on the half hour.

**Search**

- Search lists channels, apps and your own music as you type, without waiting for anything else to answer.
- **People**: type a name, and OK on somebody shows their films and shows. It isn't on a child's screen.
- What's really called that comes first, then people, then everything else Silo found.

**Films & shows**

- Play on a show opens the player straight away, and waits there for Silo to say which episode is next. It never guesses.
- Marking a whole show asks first, as it can't be undone.
- A subtitles button on the remote goes straight to the subtitles in a film.
- Signing in to Silo carries on if one answer goes astray. Trying another Silo's address leaves you signed in to yours until you're in.
- After a restart, everybody's rows from last time are there at once.
- **Remove from Watched**, when you hold OK on a title or behind the three dots on its page, has Silo forget you've watched it. It can't be undone, so it asks first.
- A collection with no picture had its name on it twice. It doesn't any more.

**Silo's settings**

Harbour now goes by what each person has chosen in Silo's own apps, so there's nothing to set here:

- How far left and right skip.
- Whether the next episode is offered, whether it plays by itself, and how long before the end.
- Hiding the pictures of episodes you haven't started, and what they're about.
- The age a film or show is suggested for, on its page.

If you'd already turned off playing the next episode in Silo, Harbour now does as you asked.

**Games**

- A PC you've moved to a cable still wakes, without pairing it again.
- Put the PC to sleep in the middle of a game and it stays asleep, unless you choose **Try again**.
- B on a controller no longer leaves a game that's on its way back. Back on the remote does.
- A controller's Home button no longer takes away the choices when something has gone wrong, and a choice nobody makes no longer keeps the TV on.
- Backing out of a game that's starting closes it on the PC too.
- When it's the PC's firewall that's in the way, Harbour says so. **Wake it** says that it's still trying.
- With 5.1 or 7.1 turned on, a game's sound could drop to stereo if the TV changed its picture mode as the game started, and stay that way. Harbour now notices and starts the sound again. There's a short gap in it when that happens.
- If Android stops a game's sound because HDMI went away, it comes back by itself. Before, the game could stay silent until you left it and went back.

**Home Assistant**

- Notifications come back by themselves after Home Assistant restarts.
- After a power cut, a card you'd used days ago no longer starts its film.
- The phone page says when Home Assistant needs a new token, where it used to say **Connected**.

**The remote**

- The menu and search buttons work from a title's page. Back from the settings returns to it.
- The Guide button says what it's waiting for while Harbour is asking who's watching.
- Long names no longer run off the edge of a menu, and **Choose apps** no longer covers the name of the app you're on.

**The phone page**

- The PIN only works while it's on the TV, and too many wrong ones make for longer and longer waits. Phones that are already in stay in.
- Something on your network could crash the home screen by sending it a badly made message. It can't any more.
- On an iPhone, you can choose the channel for a Sky number, and text boxes no longer zoom in.
- Your Immich albums and people are there without pressing **Connect** again.
- A tap on a card, or on a PC that was found, is no longer lost now and then.
- It says so when Immich or Scryer couldn't be removed, and when another TV isn't taking PINs.

## 0.23.0: Send a film from your phone

- Silo's phone app now lists this TV when you choose where to play something, even with nothing on. Before, you had to start it on the phone and move it.
- It plays on the profile the phone is on, whoever is watching here. That's only for what was sent.
- From the phone you can pause, skip about, change the sound and subtitles, skip an intro, go on to the next episode, and change the TV's volume.
- If somebody else is watching something, the phone asks before replacing it.
- The phone has to be on the same network as the TV, and on the same Silo.

## 0.22.0: Favourites, box sets and what's coming

**Subtitles**

- They only come on by themselves when the sound isn't in your language, or for the foreign parts of something that is. Before, choosing them once for a show brought them back for every episode, whatever it was in.
- Your language is the one set for subtitles in Silo, or the TV's if there isn't one.
- Subtitles you put on by hand still carry on to the next episode. For a show in your language, they're gone the next time you watch.
- Foreign parts now come on without anything being set in Silo. Turn them off, and that show remembers.
- Subtitles a file wrongly marks as foreign parts are left off.

**Films & shows**

- **Favourites** and **ratings**: the heart and the star on a title's page. Ratings are out of five stars, with halves.
- **Your lists**, beside Collections in **Browse everything**, has your watchlist, favourites, ratings and everything you've watched.
- **Not interested**, when you hold OK on a title, has Silo suggest less like it.
- A film's page has the rest of its box set.
- Episodes still to come are on a show's page, greyed out, with when they're on.
- Series with names go by them.
- **Shuffle** works on all your films, all your shows, or a collection. It's a button above the posters. Hold OK on a collection for it too.
- The order that mixes up the posters is now called **Random order**.

**The home screen**

- It no longer says what pressing or holding OK does. Everything still works the same, and the rest of Harbour still says.
- Game cards are now the shape of Steam's picture, so it fills the card. Before, there was a blurred strip above and below it.
- A game that's being played says so in the corner of its card, not on a bar across the picture.

**Games**

- On an NVIDIA Shield, the TV stayed in game mode after a game, because the Shield turned Harbour away each time. It now goes back to normal.
- If you'd turned on **TV's game mode** on a Shield, turn it on once more after updating, and tick **Always allow**. If the box wasn't ticked, Harbour now says so.

**Silo's phone app**

- It can see what's playing on this TV, and play, pause, skip and stop it. It can move something here from the phone too.

## 0.21.1: The right time

- The clock on the home screen and the screensaver could stay a minute behind for a whole minute. It doesn't any more.

## 0.21.0: Shuffle, and marking anything as watched

**Films & shows**

- Shows have a **Shuffle** button. It plays any episode, then another when that ends, without repeats until they've all been on. You can shuffle one series too, and turn it on or off from the menu while an episode plays.
- Hold OK on a film or a show for the quick things: resume, from the start, shuffle, mark as watched, your watchlist and Carry on.
- Hold OK on any episode to mark it as watched or not watched, or to mark or shuffle its whole series.
- The list of series says how far you've got with each. Hold OK on one to shuffle or mark it.
- The three dots on a show's page mark the next episode, the series or the whole show.

**Wording**

- Buttons in prompts are now drawn as buttons: OK, Back, Home, the arrows and the microphone. The phone page does the same.
- There's a lot less to read, on the TV and on the phone page. **Hold OK for everything else** is **Hold OK, More**, and most notes are down to a few words.
- Some things have plainer names. **Take off your watchlist** is **Remove from your watchlist**, **Ask for it** is **Request it**, **How games look** is **Picture and sound**, and **Give the sound a head start** is **Wait for the sound system**.
- If there isn't room for every prompt, the last one goes, rather than all of them being cut short.

**Games**

- Some TVs need telling to go into game mode. Harbour now does that on a Philips TV and an NVIDIA Shield, only while a game is on. Turn on **TV's game mode** in the TV's settings, under Gaming PC.
- On a Philips TV, choose there how the picture looks when there's no game on.
- Game cards use Steam's own wide picture, so it's no longer the same one as behind the menus.
- On an NVIDIA Shield, a controller's Home button now opens Steam's menu, and holding it opens Harbour's. Before, it left the game. This needs **Home button** turned on, on the phone page.
- The card for all your games says how many there are once, not twice.

## 0.20.0: Your Steam collections, and quicker games

**Games from your PC**

- Your Steam collections and favourites are rows in the Games tab. What's ready to play comes first in each, and a big one ends with **See them all**. This needs version 0.13.0 of our plugin on the PC, [decky-ha-mqtt-plugin](https://github.com/sysmoon14/decky-ha-mqtt-plugin).
- Sticks and triggers get to the PC sooner, by about 8 thousandths of a second on average.
- **What suits this TV** now picks 4K on a 4K TV. Some TVs only tell apps about 1080p, so Harbour played games at that. If your network can't keep up, choose 1080p in the game's picture settings.
- HDR games no longer stop for a moment as they begin.
- If the TV can't show a game's picture, Harbour goes back to a plainer one for a day, or until you change how games look.
- If the TV's video chip hangs, Harbour starts it again and the game carries on.
- Surround sound works on an NVIDIA Shield.
- Much of this is how [Nightjar](https://github.com/RamazanKara/nightjar), Rubylight's own app, does it.

**Finding your way about**

- The title fades as you go along a row. It used to snap from one to the next.
- In a grid, going up or down a row no longer lights up everything on the way.
- Pressing quickly in the live TV settings no longer loses a press now and then.

## 0.19.1: Live TV that comes back in step

- Live TV that loses its connection now starts again cleanly, with sound and picture together. Before, it could jerk with the sound out of step until you left the channel.
- Harbour plays what it has in hand first, then holds the last picture for a moment while the channel starts again. The sound and subtitles you picked stay picked.
- If a channel keeps stopping, Harbour moves to a backup stream.

## 0.19.0: Games from your PC

**Play your PC's games on the TV**

- There's a new **Games** tab for a gaming PC with Rubylight or Sunshine on it. The streaming is Moonlight's, built in, so there's no other app to open. The tab isn't there until you've set up a PC.
- To set it up, press the gear, then **Gaming PC**, or use the phone page. Harbour finds the PC and shows a PIN to type in there.
- OK plays a game. If the PC is asleep, Harbour wakes it first. What you played last comes first.
- You can leave a game running and go back to it. Its card says so, and holding OK on it closes it.
- If another game is already running, it asks before closing that one. That includes a game another device started.
- Games come up in search. They aren't on a child's profile unless you say so on the phone page.
- Moonlight on your other devices works as it did.

**Everything in Steam**

This needs our plugin on the PC, [decky-ha-mqtt-plugin](https://github.com/sysmoon14/decky-ha-mqtt-plugin). Without it you get the games in Rubylight's or Sunshine's own list, with the pictures they have.

- The Games tab has everything in your Steam library, and the games you've added to Steam yourself. The rows are what you played lately, what's ready to play, games to play together, and what isn't on the PC yet.
- The pictures are Steam's own, or the ones you've chosen in Steam: covers, the big picture behind, and the game's own lettering, which stays up while it starts.
- **All the games** opens every one as covers. Show only what's ready to play or what can be played together, choose by year, and put them in order: A to Z, last played, most played, newest, best liked or shuffled.
- Each game has a page that says what it is, how long you've played it, and how well it's liked on Steam. If it isn't on the PC, the page opens Steam there so you can put it on.
- Games you've hidden in Steam stay hidden.
- A Steam Family game says when others are playing every copy of it, and who that is if Steam knows. Harbour checks again as the game starts, and asks before it closes anything else for it.
- To pair the TV, somebody at the PC can press **Let it in** instead of typing the PIN. That needs Rubylight, and is off until you turn it on in the plugin.

**Everybody's controllers**

- Every controller connected to the TV is a player of its own, so games for two or more on one sofa work.
- Whoever presses OK on the game is player 1. Another can be switched on halfway through and joins as the next player.
- Hold Guide on any of them, or press Back on the remote, for a menu: controllers, picture, statistics, leaving it running and closing it.
- A controller can be the mouse for a while, for a launcher that needs one.

**Also**

- Cards for a reader don't play over a game.
- Harbour is now under the GNU General Public License version 3, as Moonlight is.

## 0.18.1: Notifications, top and middle

- Notifications now come down from the top of the screen, in the middle, level with the buttons and the time. They're clear of subtitles, the clock and a channel you've left playing on the home screen. Before, they were a large card on the right.
- A message is one low strip, only as wide as its words. A longer one gets taller instead.
- When someone's at the door, their picture is the whole card, with the words over the bottom of it. The picture is a little bigger than it was, and stays for its full 20 seconds.
- Anything else shrinks once there has been time to read it, and what's left says the one thing worth knowing: how many minutes until your programme, the score after a goal, the day something goes. Holding Home still works while it's small.
- **Hold Home** is drawn as a button, so it's easier to see that there's something you can do.

## 0.18.0: Everything in Silo, all in Harbour, and a child's profile of their own

**Everything from Silo plays here**

- Films and shows now always play in Harbour's own player. It was a trial that you turned on; now there's nothing to turn on, and the switch has gone from the gear and the phone page.
- Harbour no longer opens Silo's app. **Play it in Silo** and **Open its page in Silo** have gone from the lists, and so has **Play it in Silo instead** while something plays. If you have Silo's app, it's still under Apps, like any other.
- If something won't play, the TV says why and goes back to where you were, instead of trying Silo's app.
- The three dots on a title's page are only there when there's something behind them.
- **From the beginning** is in the player's own list now, rather than under **More**.

**Browse everything**

- Films & shows has a new card at the very front, **Browse everything**. It opens all your films as posters, eight across, with TV shows and Collections beside them at the top. It isn't on a child's screen.
- Choose by genre, decade and age rating, or only what you haven't seen or have in 4K. The posters change as you choose, and it says how many are left.
- With more than one genre, **Any of these** or **All of these** says whether a title needs one of them or every one.
- Put them in order: just added, A to Z, newest, highest rated, shortest or shuffled. In A to Z there are letters down the side to jump by.
- OK on a poster opens the title's page, and Back comes back to where you were.
- Films & shows has a row of your collections, if Silo's own rows don't already. **See them all** at the end has every one, in the groups they're in.
- Inside a collection is posters too, and one with more than five titles can be narrowed down the same way.
- A row that Silo has more of than it shows ends with **See them all**.

**A child's profile**

This is for profiles marked as a child's in Silo. Put a PIN on every grown-up's profile there too: without one, a child can simply choose somebody else's name.

- A child can ask for films and shows that aren't in the library, if Silo lets them. There's nothing to switch on in Harbour: it goes by how their profile is set up in Silo.
- OK on a film or show opens its page, as it does for everyone else, so they can choose an episode, see who's in it or watch the trailer. Before, it played at once. Their page leaves out YouTube, marking as watched and the details.
- The words under a card say what OK really does: **Have a look**, **See the episodes**, **Tune in**.
- A child's profile has no settings button, and the Menu button does nothing there. Go to a grown-up's profile, or use the phone page.
- When the TV is waiting for somebody's PIN, the settings ask for it as well. If Silo can't be reached to check one, they open without it, so nobody is locked out.
- **Choose apps** on a child's profile asks for a grown-up's PIN, and Android's page about an app isn't offered.
- Once a child has a row of apps of their own, anything not on it stays off until you add it. If an app has gone from a child's row since this update, that's why: it was installed after you last changed the row.
- The Guide button follows **Show only Silo**, football is off for a child, and the heating isn't among their controls.

**Children's channels**

- Each child has their own favourites, last channel and recently watched. Their favourites start as everybody's, until the first change.
- You can choose which channels they have, under **Children's channels** on the live TV page. Tick whole lists, and allow or block single channels.
- Any other channel just isn't there: not in the guide, the rows or search, and not by typing its number.
- Once you've ticked some lists, all of them have a row on their home screen, whatever they're called, and search finds what's on them.
- When any child has only some channels, Live TV is hidden until somebody has entered a PIN.
- It's in backups, and goes to a TV that follows this one.

**Easier on the TV**

- Drifting photos on the screensaver draw about half as often as they had been, as they were always meant to. It's the same to look at, and less work for a TV left on all night.
- Ten seconds after something else has the screen, the home screen gives up the pictures it was holding, so there's more room for a film. They come back as you come home.

**Put right**

- When a film is made longer in the guide, what used to follow it no longer shows as what's on instead.

**Live TV under its own name**

- Harbour no longer brings anything across from the separate live TV app it once had, as every TV that used it has moved. That part of the live TV page has gone, and only `harbour://` links open Harbour.
- **In Home Assistant, each TV's live TV is made again under Harbour's name.** The old one stays there, unavailable, until you delete it. Automations, dashboards and anything that sends to the old topics need changing: they now begin `harbour`, unless you've chosen your own under **Topics**.
- Backups saved before this still work. One from a TV that was in Home Assistant puts its old topics back too, so change those under **Topics** afterwards.

## 0.17.2: A head start for every film

- **Give the sound a head start** now works with Dolby TrueHD and DTS, which is what most films copied from a Blu-ray have, with or without Atmos. Before, they started straight away whatever it was set to, and the first words could be missed.
- After a pause they carry on from where they stopped, instead of going back a few seconds.
- The silence is made to match the film's own sound, Atmos and all, so a soundbar or amplifier shouldn't have to change over when the film begins. The one exception is DTS-HD, where the silence is ordinary DTS.

## 0.17.1: Leaving soon, out of the way

- **Leaving soon** is now the last row in Films & shows. It moves up to second when something you haven't kept is within three days of going, and back again once that's kept or gone. It never moves while you're on it.

## 0.17.0: A page for every film and show, and the first words

**Before it plays**

- OK on a film or a show now opens its page before it plays, on every row, in search and on Carry on. OK again plays it, or carries on where you left off. The remote's play button still plays it straight from the row.
- The page has what it's about, its episodes, the cast and crew, trailers and extras, more like it, and the details. Down goes through them, and Back goes to the top.
- A show opens at the episode you're on, with a bar on the one you've started and ticks on the ones you've seen. Up from the episodes chooses another series.
- OK on someone in it shows what else they've been in, without having to start the film first.
- If you have more than one copy of a film, you can choose which to play, under Details. That needs films to play in Harbour.
- The page takes the place of the list you got by holding OK. From the start, Watchlist and Mark as watched are buttons on it, and the rest are behind the three dots, including **Put it on a card**. Holding OK opens the same page, except on something that's leaving soon, where it has a short list with **Keep it** at the top.
- A child's screen is as it was: OK plays at once, and holding OK has the short list.

**The first words**

- Films and shows played in Harbour now give a soundbar or amplifier a moment to wake up, so it doesn't miss the first words. The title stays up a little longer while it's sent silence, and then the picture and the sound start together.
- After a pause it does the same, and carries on from exactly where it stopped instead of going back a few seconds.
- **Give the sound a head start**, under the gear or on the phone page, says how long. It's 2 seconds on a box connected by HDMI, or a TV that sends its sound out that way, and off on a TV using its own speakers. If words are still missed, go up; if the wait feels long, come down.
- DTS and Dolby TrueHD sound can't have a head start yet. Those films start straight away, and go back after a pause as they did before.

**Leaving soon**

- If Scryer clears old films and shows out of your library, Harbour now says what's about to go, and lets you keep it. Connect it on the phone page, under **Leaving soon**. Nothing changes until you do.
- Films & shows gets a row of what's leaving, with the days left on each. Hold OK on one and choose **Keep it**, or use the button on its page.
- **Go through them all**, at the start of that row, shows everything at once, to tick what stays.
- Three days before anything goes, a note in the corner says so, once.
- None of it is on a child's profile.

**On the home screen**

- A lamp at the top goes straight to the room's controls and cameras. Before, you went down through every row to reach them.
- Search, settings, the screensaver and the room have their names under them when they're highlighted.
- Below the cards it says how many more rows there are, as well as what the next one is.

**In settings**

- Left and right change a setting, both ways, and arrows show which ones they work on. OK still goes on to the next choice.

**Watching and searching**

- In a film, holding OK opens the menu, as it does on a channel. It doesn't leave the film paused.
- Changing channel no longer uses something Android 9 doesn't properly have, which could have closed Harbour on those TVs.
- In search, something on a channel without a badge has the programme's name in large letters, with the channel underneath. It was the other way round.

**Easier to read**

- The smallest lettering on cards, badges and the film player is a little larger.
- Messages have a second line if they need one, and longer ones stay up for longer.
- The highlight in the TV guide and football is gold, as it is everywhere else.
- With animations turned off in the TV's accessibility settings, highlights and rows go straight to where they're going. Pictures still fade.

**Setting up**

- A TV that isn't on your network yet says so, and OK opens its network settings.
- The phone page is in groups, and opens on whatever isn't connected yet.
- Room controls can be moved down as well as up.
- Boxes and buttons on the phone pages have clearer edges and are easier to tap.

**Behind the scenes**

- Moving along a row redraws only the part of the screen that moved, where it used to be all of it.
- When Harbour clears out its saved pictures, the ones nobody has looked at for longest go first. It used to be the oldest, which are the ones on your home screen every day.
- A long list of channels is read in faster.

## 0.16.5: Backup streams, and a tidier corner

- Back clears what's in front of a channel first: what's on, a number half typed, or the picture's details. With nothing there it goes to the corner as before.
- The corners of the small picture are round whatever is behind it, in the TV guide and on the home screen.
- With a plain background, a channel you stop fades away instead of leaving its last picture up for a moment.
- A 4K channel that keeps stopping to buffer now moves to its HD stream by itself, and says so. Twice in three minutes is enough, or one stop of eight seconds. It then starts in HD for the next three hours.
- A channel that isn't 4K moves to its next stream after three stops in three minutes.
- A stream your provider turns down is asked for twice more, within two seconds, before Harbour settles for another. Some refuse for a moment when the last stream has only just closed, which sent you to a lower quality than the one you'd picked.
- When Harbour does switch to a backup stream, it says why.
- Choosing a stream yourself, by holding OK on the channel, always gives that one another go.

## 0.16.4: On its own

- Switching the old live TV app off in Android's settings now counts the same as uninstalling it: Harbour answers its old links straight away.
- The TV guide's hints read properly when there's more than one of them.

## 0.16.3: Clearer logos

- Channel logos with dark lettering, such as Sky Sports, go on a light card so they can be read.
- A channel that runs dry for a moment gets a little longer to come back by itself before it's fetched again.

## 0.16.2: Recordings that keep going

- Skipping several times in a row through a recording no longer freezes the picture and drops you back to live. A short skip forward is there at once, and a longer one takes about two seconds.
- If the provider trips up part way through a recording, it's picked up again from the same place.

## 0.16.1: Live TV, tidied up

- Up and down show what's on the other channels while yours carries on, and OK goes to one. Back or a few seconds' wait stays where you are. The channel buttons still change channel straight away.
- Back while watching does the same as Home: the channel goes to a corner of the menus. Back again straight away stops it. So do **Stop watching**, at the end of the list you get by holding OK, and a Stop button.
- Back from a match's channel goes to the match, with the channel in its corner.
- In the TV guide, Back goes up to the groups from wherever you are in a list. Back again closes it, and so does the Guide button.
- The progress bar in the corner picture no longer sticks out past its rounded edge.
- Movement is steadier on TVs that ask for frames faster than they can show them.
- A channel opened from outside Harbour, such as from Home Assistant or a link, has its number straight away and can be started from the beginning.
- A recording of something that's still on says **Recording** instead of Now.
- White badges, such as Liverpool's, can be seen on the highlighted match.
- The TV guide and the football fade in and out with less work for the TV.

## 0.16.0: Live TV in Harbour

Everything the separate live TV app did, Harbour now does itself. Channels, the TV guide, football, reminders and Home Assistant's controls are all part of the home screen, so there's no other app to open and wait for.

**Moving over**

- If that app is on this TV and paired, Harbour brings your playlists, logins, favourites and their order, picked streams, teams and reminders across by itself, once. After that you change them in Harbour. The app's own copy isn't touched.
- Without it, **Live TV** has a card for setting it up from your phone.
- The app doesn't say which reminders were for every episode, or for every match your teams play. Harbour works it out from the ones it has, so look through **Reminders** once.
- If the app was connected to Home Assistant, Harbour takes its place there as the same TV, and turns that connection off in the app so there's only ever one.

**Watching**

- OK on a channel that's playing behind the menus moves them away and turns the sound on. It's the same stream, so nothing starts again.
- Up and down change channel. Left goes back to the last one. Right shows what's on the others. OK says what's on, and holding it has everything else: subtitles, sound, picture shape, sleep timer and streams.
- Home keeps the channel going in a corner while you browse, and Home again fills the screen with it. Back takes you to the menus with it playing silently behind them.
- Channels that keep recordings can be paused, wound back and started from the beginning.
- If a channel stops, Harbour starts it again, then tries its other streams, and says what it's doing.

**Finding something**

- **TV guide** is just before your first channel, one press to the left. A Guide button opens it from anywhere in Harbour. What you were watching carries on in its corner.
- Each group of channels has a row of its own under yours, with what's on, how long is left and what's next.
- **Football** has today's matches by competition, with scores, and who's showing each one. It can remind you, and say when one of your teams scores.
- Search finds any channel by its name, what's on now or later, and what can be watched again.

**The rest**

- Everything about live TV is set up from the phone page: playlists, channels and their order, groups, Sky numbers, football, reminders, Home Assistant and backups. One TV can also follow another, so you only do it once.
- The guide is only refreshed while nothing is playing, here or in another app, and nobody is pressing buttons.
- Links that used to open the app open Harbour once it has gone. Harbour has its own too: `harbour://tvg/BBCOne.uk`, `harbour://guide` and more, in the README.

Also in this version: posters and photos in the player's cast lists are fetched three at a time, and no longer wait for the film's own pictures.

## 0.15.2: Smoother fades

When the picture behind the menus changes, it now takes much less work, so it stays smooth on TVs with modest graphics chips.

- Measured on a 2021 Philips TV, every one of those fades had been running at about 48 pictures a second instead of 60, with or without a channel playing.
- The shading behind the words is worked out once and kept, rather than again for every frame.
- Plain colour is no longer painted where a picture hides it.
- Nothing looks different.

## 0.15.1: Known for, without the wait

The first time you opened someone under Cast, Harbour could take so long to work out what they're known for that it gave up and only showed what's in your library.

- Someone who's been in about 100 things took 6 seconds on a Shield. It now takes 0.2.
- Someone who's been in more than 250 took 45 seconds. It now takes 0.7.
- What's shown, and the order it's in, hasn't changed.

## 0.15.0: Channels as you browse

Stop on a channel and it plays behind the menus, silently. Press OK and the live TV app opens it with sound, as before.

- It's a trial, so it's off until you turn on **Play channels as you browse (trial)** from the gear at the top.
- It needs version 0.10.0 of the live TV app on the same TV. Settings say so if yours is older.
- What's on is now the headline, with the channel above it.
- Only one channel plays at a time. It stops as soon as you move on, before anything else opens, when the screensaver starts, and after three minutes without a press.
- If your TV account's streams are all in use, the background stays as it was. While a channel plays here it does count as one of them.
- 4K and HDR streams are left alone, so the TV doesn't switch modes as you browse. It isn't on a child's screen.
- Button presses come first. Moving on never waits for the channel, for the live TV app or for your provider, and nothing behind the cards changes until you've stopped.
- If the live TV app is slow or has frozen, it no longer holds up your lights or a search of your library.
- If it slows the menus on a TV, Harbour turns it off there and says so. The set-up page on your phone says how quickly channels appear, and how quickly presses are answered with one playing.

## 0.14.0: What you know them from

Press OK on someone under Cast, and Harbour now shows what they're best known for first, whether or not you have it.

- They slide to the left and stay there, with their age, and the posters fill the rest.
- A white play badge means it's in your library, and a gold tick that you've seen it. No badge means you don't have it.
- A series of films takes one place. OK opens it to show them all.
- After their best 20 comes a thin line, and then whatever else you have with them in it.
- OK on something you don't have says what it's about, and you can ask for it there and then, if Silo lets you.
- It needs an API key or token from TMDB, the online film database, once on each TV: on the set-up page, under **Silo**. They're free. Without one, nothing changes. A child's profile never uses it.
- TMDB is only asked when you press OK on someone, and only told who.

## 0.13.0: Who's in the scene

Pause something in Harbour and press Up twice: whoever is in the scene now comes first, with the rest of the cast behind them.

- Immich's own machine learning works out who it is, on your network, by comparing the picture with Silo's photos of the cast. Nothing leaves your home, and nothing is added to Immich.
- They stand apart from everyone else, who is dimmed under **Rest of the cast**.
- It works while something is playing too, and then takes a moment longer.
- It starts as you pause, so it's normally ready before you ask. It never holds up the film or the menus.
- It has to be set up once: open Immich's machine learning to your network, then type its address on the set-up page, under **Immich photos**. The README says how. Without that, nothing changes.
- It can only know people who have been facing the camera in the last few seconds, and who Silo has a photo of.
- Cartoons are left alone.
- Fixed: a film could start without its sound on a box connected by HDMI, if the TV had to change to the film's own rate. It now waits for the sound to come back.
- The film's name stays up until the film can really play, so it no longer sits on its first picture as if it were paused.
- Fixed: leaving a film with Home and then choosing another opened the Silo app, or did nothing if it was more than five minutes later.

## 0.12.1: Cards over Harbour

- A card always plays when Harbour's home screen, or something playing in Harbour, is what's on the TV. If you'd chosen to ignore cards while a games console is on, one that had been left on stopped them there too.
- A card that is ignored now says so on the TV, and why. You can tap it again straight away, instead of waiting ten seconds.
- When a card turns the TV on, the film waits until the screen has lit up, so you don't miss the start. It waits until eight seconds after the TV came on, which you can change on the set-up page. Nothing else waits.
- Leaving a film whose card turned the TV on goes to Harbour's home screen, not to whichever input the TV was last on.

## 0.12.0: Cards

With a card reader by the TV that Home Assistant knows about, a tap of a card plays a film in Harbour, over whatever is on.

- Turn on **Play cards on this TV** on the set-up page on your phone. Then hold OK on a film or show, choose **Put it on a card**, and tap the card. For a show, it's any episode or the next one.
- A card left on the reader plays once, however long it stays, and two left together don't fight. A card for what's already on does nothing.
- Cards play as a child, if Silo has one, without asking who's watching. The set-up page changes who, lists what's on each card, and can ignore cards while something in Home Assistant is on.
- A card can turn the TV on too, with a small automation in Home Assistant. The README has one to copy.

## 0.11.0: Who's that?

While something plays in Harbour:

- Press Up for the chapters, then Up again for the cast, with their faces. Cast is in the Down menu too.
- Press OK on someone to see what else you have with them in it. What you've already seen comes first, with a tick, so you can tell where you know them from.
- Press OK on one of those to watch it now, or to put it on your watchlist. Your place in what's playing is kept.
- Nothing is looked up until you open the chapters or the menu, so things start as quickly as before.

For a series it's the main cast, as Silo doesn't say who is in each episode.

## 0.10.1: Carrying on, and voice search

* Something you've watched before and are part way through again carries on from where you were. It used to start over.
* Voice search listens on the search page itself, and the words appear as you say them. It used to go through Google's own voice screen, which some TVs refuse. Android asks once whether Harbour may use the microphone, and it's only on while the microphone is lit.
* If voice search doesn't work, Harbour says why.
* A channel's card moves on to the next programme the moment one ends.

## 0.10.0: Photos from either side

* On the photo screensaver, upright photos are in a frame, and take turns on the left and the right. Each floats in from its own edge as the last one leaves by the other, and the clock crosses to the side that's free. When and where it was taken is underneath. Wide photos still fill the screen.
* What's behind an upright photo is smoother, without steps in a plain sky.
* With aerials among your photos, the words for an aerial no longer stay up over the photo after it.

## 0.9.0: Search finds what's on TV

* Search finds programmes. Under your library, **On TV** has what's on now or coming up by that name, with the channel and the time. OK watches what's on now, or sets a reminder for something later. This needs version 0.9.0 of the live TV app, and is never on a child's screen.
* While watching, the time is at the top left with the controls. It and "Ends at" keep up while you're paused.

## 0.8.1: Ask for what's missing, and TV reminders

* Search looks beyond your library. Films and shows Silo hasn't got come underneath, with a plus in the corner. OK shows what it is, and asks for it: a film, or just the series you pick. It works if requests are set up in Silo, by Silo's own rules for each person, and never on a child's screen.
* What you've asked for is on the search page before you type, with how far it has got. The TV you asked on says so when it's ready, and holding Home then opens it.
* Hold OK on a channel for what's on there later, and OK on a programme sets a reminder. The channel's card shows a bell. A note comes up in the corner a couple of minutes before, whatever is on, and holding Home tunes in. Reminders are the live TV app's own, so they're the same ones as in its guide. This needs version 0.8.3 of it.
* Films and shows say how good they are, after their year and length: 4K, HDR10+, HDR or Dolby Vision, and Atmos, 7.1 or 5.1. That is on the home screen, inside collections and in search. The player says what is really reaching the TV, which can be less than the file has.
* While watching, OK brings up the controls and the film carries on. OK again pauses it, with a large mark in the middle to say so. Play and pause on the remote still act at once.
* Carrying on after a pause goes back 3 seconds, for sound systems that miss the first words. Choose 2, 3, 5 or 10 seconds, or off, on each TV: from the gear at the top, or the set-up page on your phone.
* Coming back from something you started from Carry on, the highlight is on it, wherever in the row it now is.
* Letting one episode run into the next no longer ends with being asked who's watching.
* The film player can be turned on and off from the set-up page as well.
* The film player has a new look. The picture and logo stay on the screen from the moment you press OK until the film begins, chapters have bigger pictures, skipping shows a strip of what's to either side, the list of choices is a small menu in the corner, and the next episode has a card with its own picture.
* Films start sooner, and leaving one is quicker. Harbour is also as quick straight after an update as it is a week later: until now Android left each new version slow until it got round to it some night. That begins with the update after this one.
* Skipping about in a large 4K film is much quicker: under a second, where it could be four. A skip no longer leaves a still picture with the sound running on.
* Subtitles say which is which when the film does: with sounds described, commentary, sing-along, or which kind of Chinese.
* The home controls, and the film player's, open smoothly the first time as well, and presses in the player answer sooner.
* The glass on the home screen is properly frosted: smoother, darker, and coloured by what's behind it.
* Left alone, the whole screen dims, the background too, and brightens at the first press.
* A channel card opens exactly the channel it shows, even when two channels share the same guide listing. With version 0.8.3 of the live TV app, **TV guide** opens on the channels themselves instead of the app's menu.
* What's on a channel is asked for again as soon as a programme ends, so channels with short programmes always say.

## 0.8.0: Films in Harbour itself, to try

Films and shows from Silo can play in Harbour instead of being handed over to Silo's app, so nobody is asked who's watching and nothing flashes past on the way. It is a trial and starts switched off: turn it on from the gear at the top, under **Play films in Harbour (trial)**, on each TV you want it on.

* Press up while something plays for its chapters, as a row of pictures. Left and right go along them and OK jumps there. A film without good chapters is divided into even scenes.
* The controls show the film's own logo instead of its name, and who is watching.
* Skipping shows a picture of where you'll land.
* Intros, recaps and credits can be skipped, by a button or by themselves, whichever that profile has chosen in Silo.
* Down has chapters, subtitles, sound, the next episode, a sleep timer, and which version to play if there are several.
* Your place, what you've watched, and your choice of sound and subtitles are all kept in Silo, as before.
* If something won't play, it goes to Silo's app by itself. **Play it in Silo instead**, at the end of the same list, does that whenever you like.

## 0.7.1: More of your photos

* The TV keeps up to 300 of your photos instead of 60, and each day the ones that have been shown make way for others. A TV with little space to spare keeps fewer.
* It remembers which photos have been shown, even when the screensaver stops and starts, so none comes round again until nearly all the rest have been.
* The set-up page always comes up, even if you leave that screen and go straight back to it.

## 0.7.0: Pictures from what you're on, and a screen for children

Backgrounds

* Stop on a film or show and the background becomes a picture from it, never the one on its card. Nothing changes while you are still moving along. Each picture is found once, while nobody is pressing anything, and kept on the TV. It is at least 1920 by 1080, and checked for being sharp. It needs Harbour to be signed in to Silo as an administrator; nothing in Silo is changed. It can be for everyone, only for a child, or off.
* Left alone for 10 seconds, everything dims where it is and the picture behind it brightens. After 3 minutes the screensaver starts. Both times can be changed, and the moon at the top of the home screen starts the screensaver now.
* In the screensaver each photo moves very slightly, and left and right go through them. OK or Back leaves it. All of that works in the TV's own screensaver too, if you make that one Harbour, and Play carries on with what was paused underneath.

A screen for children

* When whoever is watching has a child's profile in Silo, Harbour dresses for them. Everything is where it always is, but rounder, brighter and with fewer words.
* Behind Live TV, Apps and any title without a second picture is a drawn landscape. There are five. A treehouse and a coral reef are for the day, a lake at dusk and the northern lights are for the evening, and another planet is for any time. They come with Harbour, so there is nothing to download.

Apps

* Each person has their own row of apps.
* Apps can wear an icon pack, and any one of them can have any picture from the pack, found by name on the TV or a phone, or one of your own.

Lights, heating and cameras

* OK on heating opens everything it can do, with boosts by the half hour, hour or two hours if yours can. Hot water can be a control too.
* A light that only goes on and off is no longer offered dimming, even if it says it can.
* The controls put themselves away smoothly.
* One person walking past a camera is one interruption, not one for each part of its view.

Set-up

* Point your phone's camera at the code on the TV and you're in. The page can be left on after the TV leaves its set-up screen, so you can watch what you change happen.
* The page saves as you go, puts doorbells first, shows each camera once, and explains what happens when someone is outside.
* The button for the accessibility settings works on TVs that keep them somewhere else.

And

* The line above each title that said which app it came from has gone. A match still says which competition it is.
* After a restart or an update, cards could stay blank until you pressed something. They fill in by themselves now.
* "Who's watching?" could be skipped if the TV opened a second copy of the home screen. There is only ever one now, and an unanswered question is asked again.

## 0.6.1: A smoother first update

* The first time you update, Harbour takes you straight to the switch in Android's settings that allows it, and carries on with the update when you come back.
* The message after an update waits until you've said who's watching.
* Now and then a title's card came up without its lettering. It doesn't any more.

## 0.6.0: Inputs, TV settings and updates

* The TV's HDMI inputs are a row under your apps. OK switches to one. They use the names you gave them on the TV, and search finds them.
* The gear at the top opens a short settings list: the TV's own settings, set-up from your phone, which home screen the TV opens on, and updates.
* Harbour finds its own updates. A gold dot on the settings button means there is one; OK fetches it and Android asks before putting it on.
* Coming home asks for your channels again, so a new favourite is there at once.
* Photos you choose on your phone just as the last batch arrives are no longer left until the next day.
