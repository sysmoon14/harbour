# Harbour

A small home screen for Android TV. It brings together what's next in Silo and its collections, live TV, the games on your PC, your apps, and this room's lights, heating and cameras from Home Assistant. Live TV, films, shows and games all play in Harbour itself.

This is a test version. It works on Android 9 and later.

## Install

Turn on developer options and network debugging on the TV, then from a computer:

```sh
adb connect <tv address>
adb install -r harbour.apk
adb shell am start -n dev.sysmoon.harbour/.HomeActivity
```

The first install can also be the `harbour.apk` from this page's releases. After that Harbour updates itself.

Press OK on "Connect Silo". If the TV isn't on your network yet, it says so and OK opens the TV's network settings. Then it shows a code: point your phone's camera at it and you're in, ready to connect Home Assistant, Silo, live TV and Immich. There is an address and a PIN to type instead if you'd rather. The PIN only works while it's on the TV.

The page opens on whatever isn't connected yet, Silo first. It saves each change as you make it, except where there's a button to press. It closes when the TV leaves the set-up screen, unless you turn on **Keep the page on**, there or on the phone. Then you can go back to the home screen and watch your changes appear. It stays on, even through a restart, until you turn it off, and anyone who has scanned the code can use it until then.

### The Home button

Harbour uses an accessibility service to answer the Home button. It is asked for button presses only and cannot read the screen. Turn it on from the set-up screen, which opens the TV's accessibility settings, or run the command shown on the phone page, which keeps any other accessibility apps you use. Some TVs have no such screen to open; on those it opens the TV's main settings and says where to look.

* Tap Home: Harbour.
* Hold Home: this TV's controls and cameras, over whatever is playing. While someone is at the door, it opens that camera instead.

### The home screen

The Home button service covers the button. What the TV opens on after a power cut, or when you press Back out of an app, is a separate setting: the gear at the top, then **Make Harbour the home screen**. Android asks you to confirm. If a TV doesn't offer that, use a computer:

```sh
adb shell cmd package set-home-activity dev.sysmoon.harbour/.HomeActivity
```

Your old launcher stays installed. To go back to it, choose **Use a different home screen** in the same list and turn off the Home button service. To remove everything: `adb uninstall dev.sysmoon.harbour`.

## Settings and updates

The gear at the top, or the remote's menu button, which works from a title's page too (a Shield keeps that one for itself): the TV's own settings, set-up from your phone, Harbour's skin, backgrounds and the screensaver, the home screen, and updates. Arrows either side of a setting mean left and right change it. OK goes on to the next choice.

Harbour looks for a new version when it opens, a few times a day at most. A gold dot on the gear means there is one, and **Update** is then first in the list. OK fetches it and Android asks before putting it on. The first time, it opens the switch in Android's settings that lets Harbour install apps: turn it on, press Back, and the update carries on. Nothing is fetched until you choose it, and Android refuses any build that isn't signed with the same key.

A TV can be the one that tries new versions: turn on **Get new versions early on this TV** under Updates on the phone page.

If you use TalkBack or another screen reader, Harbour tells it what the highlight is on as you move: cards, search, a title's page, the guide, music, the room's controls, the speakers, and the lists in settings. While a film plays it's told where you've skipped to, when it's paused, and what's being offered, such as the next episode.

### Skins

**Skin** in the same list gives Harbour another layout. Left and right go through them, and each is on at once. Whatever you can do in one, you can do in the others.

| | |
|---|---|
| **Harbour** | The one it comes with: words over a picture that fills the screen, and a row of cards |
| **Focus** | One large picture at a time on black, lit by its own colours. Apps are in a grid |
| **Gallery** | Tall pictures in rows. The one you're on opens out with a bright ring round it, and the tabs are down the left |

The home screen, the TV guide, a title's page, **Catch me up** and the room's controls are laid out afresh in each. Other pages stay where they were, and change their colours and lettering. In Focus and Gallery, a channel you stop on plays inside its own picture.

Each TV has its own skin. A child's profile has its own look and keeps it.

## Who's watching

Harbour asks each time you come home from another app, wake the TV or end the resting screen. OK chooses; Back keeps whoever it was. With one profile it never asks, and the phone page can turn the question off. A profile with a PIN needs it again each time.

Every row and search is asked for as that person, so Silo decides what they may see and Harbour shows nothing else. Changing person changes the rows at once, and one person's rows are never shown to another.

A profile marked as a child's in Silo gets a child's screen: the same layout, with big round lettering and white-framed cards. Behind everything but a film or show is a drawn landscape. It says what's left of a film in whole words.

### A child's profile

Put a PIN on every grown-up's profile in Silo. Without one a child can simply choose somebody else's name, so Harbour doesn't ask for anybody's PIN before the things below either. The phone page says whose is missing.

* **Settings** aren't there: no gear, and the Menu button does nothing. Change things from a grown-up's profile, or on the phone page. If nobody has entered a PIN yet, the settings ask for one.
* **Asking for films and shows** goes by Silo. If it lets that child ask, they can in Harbour, and whatever Silo does about approval and limits is the same.
* **A title's page** has nothing on it that leads out of Harbour, and neither does search.
* **Questions about a film's story** aren't there, as nobody can say what the answer will be. What was just said and **Catch me up** are.
* **Channels** can be limited to the ones you choose, and they have their own favourites: see [Children's channels](#childrens-channels).
* **Apps** are the ones on their row. Moving one is up to them, but **Choose apps** asks for a grown-up's PIN, and once the row is their own, anything installed later stays off it until you add it. Silo's own tile is worth taking off, as it opens as whoever used Silo last.
* **Heating** isn't among their controls. The lights and the rest still are.
* **Music** isn't there, and neither is what's playing in other rooms. They can still pause somebody else's on this TV, or turn it down.
* **Games** aren't there, unless you turn on **Show games on a child's profile** under Gaming PC on the phone page.

The phone page can also give a child's profile only Silo: no Live TV, no Games and no Apps, there or in search.

If Silo can't be reached, nobody's PIN can be checked. The settings open without one until it's back, so that you can put things right.

## Silo's rows

They're all under **Films & shows**.

* **Carry on**, the first row, is what each person is part way through. It's only there when there's something in it.
* Under that are the rows Silo's own home screen has, in its order, including your collections. Down goes to the next row. If Silo doesn't put your collections there, Harbour adds a row of them after the first.
* **Rows on the home screen**, in settings, changes any tab's rows for whoever is watching. Left and right move a row up and down, and OK hides it or brings it back. Changes to Silo's own rows are saved in Silo, so that person sees the same everywhere. The rest are kept on the TV.
* **See all**, at the end of a row, has the rest of it, where Silo has more than it shows there.
* OK on a film or a show opens its page. OK again plays it, or carries on where you left off. The remote's play button does that straight from the row. For a show it waits until Silo says which episode is next, and never guesses.
* Hold OK on one for the quick things: resume, from the start, shuffle, mark as watched, your watchlist, your favourites and Carry on. **Not interested** has Silo suggest less like it.
* **Remove from Watched**, there and behind the three dots on a title's page, has Silo forget they've watched it, and how far they'd got. For a show that's every episode. It can't be undone, so it asks first. Marking something as not watched leaves it in Watched.

### Shuffling and marking a show

* **Shuffle**, on a show's page, plays any episode from its start, and another when that ends. Silo picks them, and doesn't repeat one until they've all been on. The menu while one plays turns it on or off.
* Hold OK on an episode to mark it as watched or not, or to mark or shuffle its series.
* The list of series, at the right above the episodes, says how far you've got with each. Hold OK on one to shuffle or mark it.
* The three dots mark the next episode, the series or the whole show. The whole show asks first, as that can't be undone.
* **Shuffle** above the posters in **Browse everything** plays any of your films or shows, and inside a collection any of what's in it. If there's more than one library of films or shows, it asks which. It isn't there while anything is filtered out.
* Hold OK on a collection to shuffle it.
* A child can shuffle a show or a collection, but not mark.

### Going through everything

**Browse everything** is the card at the front of the first row of your library in Films & shows, which is under **Carry on** if that's there. The highlight starts on the title after it, so it's one press left. It opens your films, with TV shows, Collections and Your lists beside them at the top.

* The buttons under those choose what's shown: genre, decade, age rating, only what this person hasn't seen, and only 4K. The posters change as you choose, and the top says how many are left. **Clear** takes it all off.
* With more than one genre, **Any of these** is everything with at least one of them, and **All of these** only what has every one.
* The button on the right is the order: just added, A to Z, newest, highest rated, shortest or random. TV shows have no shortest, as Silo mostly doesn't know how long they are. In A to Z there are letters to the right of the posters, and OK on one goes to the first title under it.
* A tick is something this person has seen.
* OK opens a title's page, and holding OK does what it does on the home screen. Back goes to the buttons, and then home.
* Collections are in the groups Silo has them in, with the person's own first. One opens into posters, in its own order to begin with. With more than five titles it has the same buttons.
* **Your lists** has your watchlist, your favourites, what you've rated and what you've watched, newest first. **See all**, at the end of one, has the rest of it.
* Hold OK on something in Watched to take it out.
* What was chosen is forgotten when you leave.
* A child's screen doesn't have it. Their collections open as a plain grid.

It needs a Silo recent enough to answer these questions. If it isn't, or it's off, the page says Silo isn't answering, and OK tries again.

### A title's page

* The top says what it is, with buttons to play it, start again from the beginning, watch the trailer, put it on your watchlist or mark it as watched. Three dots after those have the rest, when there is any: put it on a card, mark the episode as watched, or take it off Carry on.
* **Catch me up**, next to Resume, goes over what has happened before you carry on. It has to be turned on in Silo first: see [If you've lost the thread](#if-youve-lost-the-thread).
* The heart makes it a favourite. The star gives it up to five stars: left and right change them by a half, and OK saves. None at all takes your rating off.
* Down goes through the episodes of a show, the cast and crew, the rest of a film's box set, the extras, more like it, and the details. Back goes to the top, and then to where you were.
* A show opens at the episode you're on. Up from the episodes chooses another series. One with a name goes by that.
* Episodes that haven't been on yet are greyed out after the rest, with when they're on. So are any from the last two weeks that aren't here yet. Silo has to know when they're on, and be recent enough to say.
* OK on someone in it shows what else they've been in, as it does while a film is playing.
* If you have more than one copy of a film, the details are where to choose which to play.
* Trailers and extras play in Harbour. If Silo has none of its own, they come from YouTube, without its app or an account. OK pauses, left and right skip, and Back returns to the page.
* One from YouTube has the film's own picture on the page, so nothing is fetched from YouTube just by looking. YouTube can put an advert in front of one. If it won't let a trailer play outside YouTube, Harbour tries the film's others, and says so if none will.
* Playing one from YouTube needs Android System WebView, which nearly every TV has already.
* A child has the same page, without YouTube, ratings, marking as watched or the details.

### Leaving soon

If [Scryer](https://github.com/scryer-media/scryer) clears old films and shows out of your library, Harbour can say what's about to go while there's time to keep it. Connect it on the phone page, under **Leaving soon**, with Scryer's address and an API key. Make the key in Scryer under Settings, Profile, and choose Never for when it expires, or it stops working after 90 days. It has to be made by someone who can change Scryer's settings, so treat it like a password.

* A row in Films & shows has what's going, soonest first, with the days left on each. The same days show wherever else that title appears.
* That's the last row, out of the way, until something nobody has kept is within three days of going. Then it moves up, under the first of Silo's rows.
* Hold OK on one and choose **Keep it**. It's also a button on the title's page. This gives the title the tag `keep` in Scryer, so your deletion rules there need to leave alone anything with that tag.
* **Go through them all**, at the start of the row, shows everything at once. OK keeps one, and OK again lets it go.
* Three days before anything goes, a note at the top of the screen says so, once for each day that has something leaving.
* If Scryer doesn't answer, Harbour says the title isn't kept and takes the tick off again.
* Harbour only ever adds or removes that one tag. It can't delete anything, and Scryer still decides what goes and when.
* Titles come from rules in Scryer that delete whole films or shows. Rules that only clear single seasons or episodes aren't shown.
* None of it is on a child's profile.

## Search

The magnifying glass at the top, or the remote's search button. Results come as you type or speak: channels, apps and your own music at once, and Silo's films and shows for whoever is watching, the people in them, and the rest of Spotify as soon as they answer.

* Each kind has a row of its own, with how many there are beside its name: films and shows, channels, apps, games, songs, artists, albums, playlists, radio and what's on TV.
* Go right from the letters to go along a row. The letters make way, so it has the whole screen. Left from the first one brings them back.
* A plus after the number means there are more. They're fetched as you get near the end.
* Up and down go from row to row, and each is where you left it.
* Before you type anything, **Recent searches** has the last ten you found something with, for whoever is watching. OK looks for one again, and holding OK takes it off the list, or clears them all.

From three letters on, **People** has whoever goes by that name. OK shows their films and shows, newest first, with the same buttons as **Browse everything**, and Back returns to the search. Silo finds a film by who's in it too, so anything really called what you typed comes before the people, and the rest after them, under **Also in your library**. It needs a recent enough Silo, and isn't on a child's screen.

To speak, press the microphone under the letters and wait for **Listening**. The words appear as you say them. Android asks the first time whether Harbour may use the microphone. Harbour only listens while the microphone is lit, keeps nothing, and leaves turning speech into words to the TV's own voice service, which is usually Google's. Asking about a film's story uses it the same way.

**On TV** is what the guide has by that name, on now, coming up, or already shown on a channel with catch-up. OK watches something that's on now, and sets a reminder for anything later. OK again takes the reminder off, and holding OK shows what else is on that channel. A child gets it only once you've chosen their lists of channels, and then only from those.

## Playing films and shows

They play in Harbour's own player, always on the profile you chose. Silo decides what may be watched and how it is sent, and keeps your place, so you can carry on from any other TV or phone. If something won't play, the TV says why and goes back to where you were, and the phone page has the reason too.

* OK brings up the controls, and OK again pauses. Left and right skip, with a picture of where you'll land.
* A soundbar or amplifier often takes a moment to wake, and misses the first words. So before a film, and after a pause, it's sent silence for 2 seconds while the picture waits, and then they start together. **Wait for the sound system**, under the gear, changes how long for each TV. It's off to begin with on a TV using its own speakers.
* It works with Dolby Digital, Dolby TrueHD, Atmos and DTS, and with sound the box decodes itself. With anything else, or with it off, a film goes back 3 seconds after a pause instead. **Rewind after a pause** changes that.
* Up opens the chapters, or even scenes where a film has no good ones.
* Up again shows who's in it, with their faces. OK on someone shows what else you have with them in it, starting with what you've seen, which has a tick. OK on one of those plays it instead, or puts it on your watchlist. For a series it's the main cast, as Silo doesn't say who is in each episode.
* With a free key from TMDB, OK on someone shows what they're best known for first, whether or not you have it. [Setting that up](#what-you-know-them-from) takes a minute.
* With Immich at home, pausing also works out who is in the scene and puts them first. [Setting that up](#whos-in-the-scene) takes a minute.
* Down, or holding OK, has subtitles, sound, the next episode, a sleep timer, other versions, and going back to the beginning. A subtitles button on the remote goes straight to the subtitles.
* Pausing can show what was just said, and Down can catch you up on the story or answer a question about it: see [If you've lost the thread](#if-youve-lost-the-thread).

### Subtitles

* They come on by themselves when the sound isn't in your language. That's the language set for subtitles in Silo, or the TV's if there isn't one. If the file doesn't say what the sound is, they stay off.
* When it is in your language, only subtitles for the foreign parts come on. Turn those off, and that show remembers.
* Any you choose carry on to the next episode. For a show in another language they're remembered for next time, and so is having them off. For one in your language they're only for now.

### If you've lost the thread

Silo can show what was just said, catch you up on a story, and answer questions about it. It needs Silo 0.24 or later, and none of it is in Harbour until it's turned on there:

1. In Silo, go to **Admin**, **AI Services**, and turn on **Understory**. That's all it takes to have what was just said.
2. For the other two, choose a text provider on the same page. Then turn on **Understory** in the settings of each library you want them for.

They appear in Harbour within ten minutes, or when you next come back to the home screen.

* **What was just said** comes up beside the title whenever you pause: the last few lines anybody spoke, straight from the subtitles, with no AI. Left goes back to hear them again. They stay away while subtitles are on, or while there's an intro to skip or a next episode to go to. **Just said on the pause screen**, under the gear, turns them off on that TV.
* **Catch me up** is on a title's page, and under Down while it plays. It goes over the episodes before this one, or how the last series ended if you're starting a new one, and then this one as far as you've got. A film has it once you're a few minutes in.
* **Ask about the story** is under Down as well. Say your question or spell it out, and the film waits for the answer. That goes no further than you've got to, and has the lines it came from underneath.
* Recaps and answers are written by AI, so they can get things wrong. For those, Silo sends its text provider the subtitles, what the episodes are about, and your questions. The provider may charge for it, so nothing is written until somebody asks. Silo keeps a recap once it's written.
* It all goes by the subtitles. If a film has none that Silo can read, there's nothing to show.

### How each person likes it

Harbour goes by what each person has chosen in Silo's own apps or on its website. There's nothing to set here, and a change there shows the next time they play something or come back to the home screen.

* How far one press of left or right skips, each way. Until they choose, it's 10 seconds.
* Whether the next episode is offered, whether it plays by itself, and how long before the end. Until they choose, it comes up with the credits. **Shuffle** goes on to another whatever they've chosen.
* Whether intros, recaps and credits are skipped by themselves.
* Whether to hide the pictures of episodes they haven't started, and what they're about. The pictures are blurred on a show's page and for what's next, and the rows have the show's own picture instead.
* Whether to say what age something is suggested for. It goes beside the age rating on a title's page, and the details say whose suggestion it is.

### From Silo's phone app

On the same network, Silo's app on a phone finds this TV as it finds one running Silo's own app. Choose the TV on a title's page and it plays here, whatever else is on, and the phone looks after it: pause, skip about, sound, subtitles, the next episode and the volume.

* It plays on the phone's profile. If that isn't who's watching here, the phone has Silo's server agree to it first, and the TV is signed in as them only for that.
* The TV has to be on. If somebody else is watching something, the phone asks before replacing it. It won't interrupt a game.
* The phone and the TV have to be on the same Silo. If the phone can't find the TV, check that your network lets devices see each other: guest Wi-Fi often doesn't.

While Harbour is on the screen, the app can also see it through Silo's server, from anywhere, and move what's on the phone to this TV. For that, both have to be on the same account and profile, and the server has to be recent enough and set up with Redis.

Harbour leaves out Silo's picture quality and zoom, sound delay, subtitle styles and timing, and finding subtitles online. Silo's TV channels are under [Channels from Silo](#channels-from-silo).

Press OK on your name at the top of the home screen to change profile.

## Lights, heating and doors

They peek from the bottom of the home screen in one line. Press down to raise them; up or Back puts them away. The lamp at the top goes straight to them, however many rows are in between. Holding Home raises the same panel over a film or live TV.

* OK turns a light on or off. Hold OK to dim it with left and right.
* Some lights say they can dim and can't, such as a smart plug made into a light. Harbour notices the first time you try, and doesn't offer it again. You can also say so on the phone page: tap **Dims** beside the light.
* OK on heating opens everything it can do: the temperature, following its schedule, off, and boosts. With the Hearth integration you choose how long to boost for, and hot water can be a control too. Hold OK to go straight to the temperature.
* Garage doors and blinds need OK held down.

Choose up to eight on the phone page, from any room. This TV's room comes first, and the search box finds the rest, including things with no room. Your choices stay when you change the TV's room. The arrows beside each one move it up and down.

The controls follow Home Assistant as things change, wherever they were changed from.

## Cameras and the doorbell

Choose up to eight cameras on the phone page, where doorbells come first. They sit under the controls. OK opens one full screen; left and right change camera. Home Assistant often lists a camera two or three times, with a bigger and a smaller picture: the page shows each once, and has a button for the others.

* Pictures appear first, and video takes over when Home Assistant has started it, which can take a few seconds. If there is no video, the pictures carry on.
* A camera that can only take still pictures usually runs on a battery. It isn't woken until you open it or its bell rings, and then for a minute at most. Until then its tile keeps the last picture, with when it was taken.

### Someone outside

When the doorbell rings, or a camera sees a person, its picture appears at the top of the screen, in the middle, for 20 seconds. It never takes a button press, and what you're watching carries on. Hold Home while it's there to see it full screen. A TV that is off stays off.

* The cameras do the spotting, and Home Assistant passes it on as a "person" sensor. Harbour doesn't look at the pictures itself.
* The phone page lists them by camera. A camera may have one sensor for everything it sees and others for parts of the view, such as a doorstep. Tick only the parts you care about to be interrupted less.
* One camera interrupts at most once every two minutes, however many of its sensors notice. A bell always gets through.
* Doorbells start switched on and people start switched off. Each TV has its own choices. **Show me what it looks like** puts one on the TV without anyone going outside.
* Over other apps this needs the Home button service. Without it, the picture appears only on the home screen.

## Notifications from Home Assistant

Turn on **Show notifications on this TV** on the phone page. The TV joins Home Assistant as a device with an action of its own, such as `notify.mobile_app_den_tv`, which works in any automation or script:

```yaml
- action: notify.mobile_app_den_tv
  continue_on_error: true        # the action fails while the TV is asleep
  data:
    title: Washing machine
    message: Finished
    data:
      tag: washing               # optional: a later one with the same tag replaces it
      timeout: 20                # optional: seconds, 3 to 120. 12 if left out
      color: green               # optional: a name or "#6FD08C"
      camera: camera.front       # optional: live pictures. Or image: /local/picture.jpg
```

* `message: clear_notification` with a `tag` takes one down.
* `importance: high` goes in front of any that are waiting.
* They come up at the top of the screen, in the middle. Once there has been time to read one, it shrinks to its title for the rest of its time. One with a camera stays as it is.
* On the home screen they need nothing else. Over other apps they need the Home button service.
* It never takes a button press, and a TV that is asleep stays asleep.

Turning it off on the phone page stops them. To remove the TV from Home Assistant as well, delete its device there, under the Mobile App integration.

## Cards for a reader

With an NFC reader by the TV that Home Assistant knows about, such as an ESPHome one, a card can play a film. Hold it to the reader and the film starts, over whatever is on.

* Turn on **Play cards on this TV** on the phone page. Then open a film or show, choose **Put it on a card** from the three dots, and tap the card. That also says which reader is this TV's, so one in another room doesn't play here.
* A card for a show plays any episode, or the next one if you choose that instead.
* A card left on the reader plays once, and so do two left there together. To play one again, take it off for ten seconds first. A card for what's already on does nothing.
* Cards play as one person, without asking who's watching: a child, if there is one in Silo. It can't be someone with a PIN. The phone page changes who, lists what's on each card, and can have cards ignored while something in Home Assistant is on, such as a games console.
* Ignoring is only for whatever else is on the TV. Over Harbour's home screen, or something playing in Harbour, a card always plays, even if the console has been left on. A card that is ignored says so on the TV, and can be tapped again straight away.
* If a card turned the TV on, its film is made ready and then waits for the screen to light, eight seconds after the TV came on. Change that on the phone page if yours is quicker or slower. Leaving that film goes to Harbour's home screen.

Harbour hears about a card over the line to Home Assistant it already has open, so there is nothing to set up there. That line closes when the TV is off. To have a card turn the TV on, add an automation that does only that, and Harbour plays the card when it wakes:

```yaml
mode: queued
triggers:
  - trigger: event
    event_type: tag_scanned
    event_data:
      device_id: 0123456789abcdef     # the reader's device in Home Assistant
conditions:
  - condition: state
    entity_id: media_player.den_tv
    state: "off"
  # Only a card just put down. Without this, one left on the reader would keep turning the TV back on.
  - condition: template
    value_template: >
      {% set seen = states.tag | selectattr('attributes.tag_id', 'eq', trigger.event.data.tag_id)
         | map(attribute='state') | first | default('') | as_datetime(none) %}
      {{ seen is none or now() - seen > timedelta(seconds=10) }}
actions:
  - action: media_player.turn_on
    target:
      entity_id: media_player.den_tv
```

Harbour looks at Home Assistant's history to tell a card that turned the TV on from one that has been lying there all day.

## Live TV

Your channels come from [Silo](https://github.com/Silo-Server), so you add your provider and set the channels' numbers and order there. Once this TV is signed in to Silo and live TV is turned on in it, they appear by themselves. Everything else is on the phone page, under **Live TV**, and changes show on the TV straight away.

* Each person has the channels Silo gives them, and the same favourites here as in Silo.
* A channel comes through Silo, just as your provider sends it if the TV can play that. Silo gives everybody on the same channel the one stream.
* Channels you make in Silo from your own films and shows are in the guide with the rest. They start at whatever point they've got to, and go on to the next thing by themselves. Nothing you watch on one is added to **Carry on**.
* The guide is Silo's, for up to two weeks ahead, and what a programme is about appears a moment after you stop on it.

### What Silo can't do

There's a small container for your server, [Harbour channels](channels/README.md), that fills in the rest. Enter its address and PIN on the live TV page, under **Where channels come from**. It adds:

* programmes you missed, from your provider's recordings
* a channel's other streams, for when one won't play
* sport: the scores, what's coming up and which channels may be showing it
* what to suggest
* BBC iPlayer, what's on where Silo's guide has a gap, and everything else your provider sends.

If the container is down, Silo's channels still play.

### On the home screen

* Your channels come first, with their badges, what's on, how far through it is and what's next. Hold OK on one for what's on later, and OK on a programme there sets a reminder.
* **TV guide** is just before your first channel: the highlight starts on the channel, and one press to the left is the guide. A Guide button on the remote opens it from anywhere in Harbour.
* Under them, **On now for you** has a few things worth putting on, and each card says why: a match in something you follow, what you often watch, your usual channel at this time of day, a premiere, a well-rated film that has only just started, and then the channels the country watches most. What you usually watch comes from Silo's own record, which the container needs [a key](channels/README.md#what-you-usually-watch) to read. This row isn't shown on a child's profile.
* Every group has a row of its own below that. A child's profile has those with a name like Kids, or the ones you've chosen for them.

If you've made a channel out of your own library in Silo and turned on its on-screen logo, the logo is over the picture while you watch. Its corner, size, opacity and how often it comes up are whatever you've set for that channel in Silo, and it keeps off the titles and credits if you've asked for that. A change is picked up when you next tune in, or when the next programme starts.

Stop on a channel and it plays behind the menus, silently, with what's on as the headline. **Play channels as you browse**, under **Live TV** in settings, turns that off.

* It uses one of your TV account's streams while it plays, and only ever one. It's let go the moment you move on, before anything else opens, when the screensaver starts, and after three minutes without a press.
* With Harbour channels, it's first checked that your provider has a stream to spare. If they're all in use, or a channel won't play, the background just stays as it was. While a channel does play here it counts as one of your streams: on an account with two, with somebody watching on another TV, a third TV would be turned away until this one lets go.
* 4K and HDR streams are left alone, as they would switch the TV to HDR and back. If a channel has another stream, that one plays.
* It isn't on a child's screen, and it doesn't play behind search.
* The phone page says how long channels take to appear, how quickly presses are answered with one playing, and what last went wrong.

### Watching

OK on a channel moves the menus away and turns its sound on. If it was already playing behind them it's the same stream, so nothing starts again, unless the channel has a sharper one than was needed there.

| Press | |
| --- | --- |
| Up and down | What's on the channels either side, while yours carries on. OK goes to one |
| Channel buttons | The next channel. Going past several opens only the one you stop on |
| Left | The last channel you were on |
| Right | What's on the other channels, along the bottom |
| OK | What's on. Hold it for subtitles, sound, picture shape, sleep timer, streams, and starting from the beginning |
| Numbers | That channel |
| Home | The menus, with the channel still going in a corner. Home again fills the screen with it |
| Back | Clears whatever is in front of the channel. With nothing there, the same as Home, and Back again straight away stops it |

* Once you've been on a channel for ten seconds, Silo records it for you to pause and rewind. It goes back to when you got there, up to the limit set in Silo, which is half an hour unless you've changed it. The remote's rewind button goes back, or pause and use left and right.
* Before that, it's your provider's catch-up, if the channel has it and you have Harbour channels. It keeps the last few days, and you can start what's on from the beginning. On the bar, what Silo has recorded is solid, catch-up is fainter, and there's a mark where one changes to the other.
* While you're behind, left and right skip and down goes back to live. Another channel, or going back into catch-up, ends the recording.
* Silo counts the recording as a second stream for that TV. If you limit how many streams people have in Silo and that gets in the way, turn off **Record what you're watching, to rewind** under **Live TV** in settings. Children's profiles have no recording, as Silo doesn't allow it.
* The corner picture can be reached from the top of the menus. OK opens it and Back stops it. Opening a film or another app stops it too.
* A phone's remote, a voice or Home Assistant can pause it, stop it and change it, and see what it's showing, as with any other player on the TV.
* A channel that stops, or whose picture freezes while the sound carries on, is started again, then its other streams are tried. If it's the connection that has gone, the last picture stays there while Harbour keeps asking, for about a minute. If your TV account's streams are all in use it goes on trying for ten seconds.
* **Match the screen**, in the list you get by holding OK, sets the TV's refresh rate to the channel's own, so football and anything else that moves a lot is smoother. You turn it on for one channel at a time. The screen goes dark for a moment as it changes, so Harbour waits until you've been there for a few seconds, and going from channel to channel is as quick as ever.
* After four hours without a press it asks whether you're still watching. **Ask if you're still watching** changes that.

### Guide, reminders and sport

* The guide shows one group at a time, with what you're watching in its corner. Hold OK on a programme to be reminded, of that one or of every episode. A note comes up two minutes before, whatever is on, and holding Home tunes in. If a programme moves by up to three hours, its reminder goes with it.
* Hold OK on a channel to choose which of its streams it plays. **As your provider lists them** has your provider's own lists, with nothing joined or renamed. Both need Harbour channels.
* In every skin but the first, the guide and the channels' cards have a picture from each programme, for the next two days.
* **Sport** has what's on by competition, with scores and who's showing it. Choose **My teams** and Harbour can remind you of all their matches five minutes before they start. For football it can also say when there's a goal.
* As well as football there's rugby union, Super League, Formula 1, cricket, tennis, golf, darts, the NFL, the NBA and the UFC. They're off until you tick them on the live TV page, under **Sport**.
* It all needs Harbour channels, which looks up the scores and finds the channels for every TV.

### Children's channels

Each profile marked as a child's in Silo has the channels Silo gives it, with a channel collection, and none until it does. If the profile has a PIN, it has to be entered on the TV once before their channels are known. It also has favourites, a last channel and recently watched channels of its own. To change the favourites, hold OK on a channel on their profile, or use **Children's channels** on the live TV page.

The same place can leave some of those channels out on this TV, but can't add any:

* **Every channel**, or **Only the lists I tick**. The lists are the guide's own. A list that turns up later isn't theirs until you tick it.
* **Allow or block one channel** goes before the lists, whichever way round.

Any other channel isn't greyed out or locked: as far as they can tell it doesn't exist. It's not in the guide, the rows, search or the last channel, typing its number does nothing, and a link or Home Assistant can't put it on while they're the one watching. If it's on when you block it, it stops.

With any child limited, Live TV is also hidden while the TV is waiting for somebody's PIN, as that could be the child.

### Through a VPN

A VPN app on the TV takes everything on it, and then Silo, your PC and Home Assistant can't be reached. Harbour can send just live TV through one instead. The VPN is in the [Harbour channels](channels/README.md#the-vpn) container on your server, and works with PIA.

1. On the container's page, under **VPN**, enter your PIA login and turn it on. Silo's channels go through it from then on, as it's the container that tells Silo where they are.
2. On each TV's live TV page, under **Where channels come from**, enter the container's address and PIN, if it isn't there already.

* What goes through it is everything to do with your provider: channels, catch-up, the guide and its pictures, and channel badges. BBC iPlayer goes straight there, as the BBC turns VPNs away.
* If the VPN or the server is down, live TV stops, says which it is, and goes on trying for ten minutes. A TV that has used the VPN never goes without it until you choose **Do without it**.
* The container connects again by itself, elsewhere in the same country if it has to. A channel that's on plays what the TV has in hand meanwhile, and then starts again.

### In Home Assistant

Turn on **Show live TV in Home Assistant** on the live TV page, with the address of your MQTT broker. The TV then appears there by itself, with what's on, what's next, your channels as a list, the sleep timer, the next match and reminder, how good the picture is, and buttons for changing channel, pausing and stopping.

The topics begin with whatever is under **Topics**, `harbour` unless you change it, and then the TV's own ID. Send a channel's name, number, `tvg:<guide ID>` or `id:<channel ID>` to `<base>/<id>/cmd/play` to put it on.

### Links

Anything that can open an address on the TV can open these:

```
harbour://tvg/BBCOne.uk     a channel by its guide ID, which lasts longest
harbour://name/BBC One      by its name
harbour://number/101        by its number
harbour://channel/<id>      by Harbour's own ID for it
harbour://stream/<id>       one exact stream
harbour://last              whatever was on last
harbour://guide             the TV guide
harbour://sports            what's on in sport, or with /<id> one match
```

```sh
adb shell am start -a android.intent.action.VIEW -d "harbour://tvg/BBCOne.uk"
```

## Music

Harbour plays music from [Music Assistant](https://www.music-assistant.io), which brings together Spotify, your own files and more. The TV becomes one of its speakers, and can play in time with others around the house. There's nothing else to install on the TV.

### Setting it up

1. Install Music Assistant, 2.11 or later. It's an app for Home Assistant, or runs in Docker.
2. Give everyone a user of their own in Music Assistant, under **Settings**, then **Users**.
3. Add everybody's Spotify in it. Each needs Premium. Under **Access** on each one, make the person it belongs to its owner, and share it with **Only me**. What they play and see is then theirs.
4. Open **Music** on the phone page and sign each person in. If you open Music Assistant through Home Assistant you may not have a password there: make a long-lived access token on your profile in Music Assistant and paste that instead.

The password isn't kept. A TV without Silo has one sign-in for everyone. A child's profile has no music of its own.

### Two people on one profile

If two of you share a profile, sign you both in to it. The first row of the **Music** tab is then what either of you played last, and below it you each have your own playlists and albums.

What you choose plays from the account of whoever's row it's in. To play it from the other one, open it and choose whose, or hold OK on it. Whatever you find in search plays from the account that was used last, until you choose. A playlist only one of you can see can still be played from the other's account, up to 100 songs of it at a time.

### Playing it

* The **Music** tab has what you played last, then your playlists and albums. OK opens one, and OK again plays it. The Play button on the remote plays it straight away. Hold OK to shuffle it, play it next, or put it on the end.
* An album or playlist has its songs, and OK on one plays from there. An artist has their top songs and their albums. Hold OK on a song to go to its album or artist.
* Hold OK on a song, album, artist or playlist for its radio: similar songs, chosen by Music Assistant. **Play song radio** starts one that doesn't end. **View song radio** shows you some first, and Play has just those. **Endless**, beside it, has one that goes on, with other songs. There are different songs each time, and it isn't the same as Spotify's own radio.
* Similar songs come from Spotify, through Music Assistant, so a radio can take a few seconds.
* What's playing sits in the top corner while you do other things. Go up to it: OK opens it, and Back stops it. Home opens it too, from the menus.
* With it open, OK pauses, and left and right change song. Press a few times to go past several: only the one you stop at is played. Hold OK to go to its album or artist.
* Up shows what's next. OK on a song jumps to it, and holding OK has moving it, playing it next and taking it out. Above the songs are shuffle, repeat and clear.
* The artist is behind the song, in a picture from Music Assistant. When there's more than one of them it changes every 20 seconds, and each song starts with a different one, up to eight for each artist. They move slowly while the song plays, and stay still while you're looking at what's next.
* Music Assistant looks for the pictures the first time an artist in your library is played, so they may take a few minutes to turn up. It gets them from fanart.tv and TheAudioDB, which are on unless you've turned them off there. Without any, the colours of the album's cover are used. Turning off **Matching backgrounds** turns these off too.
* The buttons for playing and skipping on the remote work anywhere in the menus, and over the screensaver. If yours has rewind and fast-forward instead, they go to the song before and the next one.
* Leave it open and it stays up for as long as the music plays. The hints go after a while, and the words move about a little so that nothing marks the screen. Anywhere else, or once the music is paused or over, the screensaver starts as usual. That has the song in its corner, and the TV stays on while the music does.
* Search finds music too. Say "play" and a name to start it straight away, or "play Slow Weather in the kitchen" to start it there.
* What's in your own library comes up first, then songs, artists and albums. Playlists have a row of their own that fills in last, as Spotify can take a few seconds over them. They're looked for once you've stopped typing, and it says **Still searching** until they're here.

Films, live TV, games and other apps have the sound first. The music pauses and doesn't start again by itself: Play carries on from the same place.

### Other rooms

Press down on what's playing for the speakers. OK adds one or takes it away, and left and right change how loud it is. Speakers that can keep in time with this TV come first. The ones that can't can have the music to themselves instead.

If this TV stops, or a film starts on it, the other rooms carry on. Hold Home over anything for what's playing in the house, with pause, next and the speakers.

One Spotify plays one thing at a time. If yours is already playing in another room, Harbour asks whether to stop it there, play in both, or leave it. With two accounts on the profile it offers the other one first, if that's free.

It can only tell that your phone is using the account if the account is in Home Assistant too, through [SpotifyPlus](https://github.com/thlucas1/homeassistantcomponent_spotifyplus) or Spotify, and the TV is connected to Home Assistant.

### From Spotify's own app

Turn on Spotify Connect in Music Assistant and choose this TV as its speaker. The TV is then in Spotify's list of devices on your phone while it's on. Songs you queue there and Jams work as they do on any speaker. Spotify keeps that list to itself, so **What's next** isn't shown for it, and other speakers are added in Music Assistant or on the TV.

### If it isn't quite right

* The gear, then **Music**, has **Play ahead by**, for a TV that's a little behind the other rooms because of a soundbar or amplifier. Turn it up until they match.
* **Speakers to offer** leaves out any you'd never choose, such as a TV's own speaker when it plays through a soundbar.
* If Music Assistant isn't answering, what you chose plays as soon as it does. Back forgets it.
* A long playlist that isn't yours can take up to a minute to open the first time. Music Assistant reads all of it before it shows any, and Spotify makes everyone who uses Music Assistant share how fast it can. If you go back while it's loading, it carries on, so it's quicker when you return.

## Games from your PC

Harbour plays the games on a gaming PC in the house, on this TV. The PC needs [Rubylight](https://rubylight.de/) or [Sunshine](https://github.com/LizardByte/Sunshine), and the games that can be played are the ones in its own list. The streaming is [Moonlight](https://moonlight-stream.org)'s, built in, so there's nothing else to install on the TV. Moonlight on your other devices carries on as it was.

### Setting it up

With the PC awake, press the gear, then **Gaming PC**, or open **Gaming PC** on the phone page.

1. Harbour looks for PCs with Rubylight or Sunshine. If yours isn't found, type its address on the phone page. If it doesn't use the usual port, put that after the address: `192.168.1.20:48123`.
2. Choose it, and Harbour shows a PIN.
3. Type that in on the PC, on the page Harbour gives the address of. With the plugin below and Rubylight, somebody at the PC can press **Let it in** instead, once **Pair a new TV with one press** is on in its panel.

There's then a **Games** tab. What you played last comes first, and at the end is the PC itself, with its settings.

### Everything in Steam

If the PC runs SteamOS or anything else with Decky on it, [decky-ha-mqtt-plugin](https://github.com/sysmoon14/decky-ha-mqtt-plugin) tells Harbour about the whole of Steam. Turn on **Show my games on the TV** in its panel. There's nothing to set up on the TV.

* The tab then has every game in your library and the ones you've added to Steam yourself, with Steam's pictures or the ones you've chosen there. Games you've hidden in Steam are left out.
* Collections you've made in Steam, and your favourites, each have a row, with what's on the PC first.
* The first card has every one as covers, to go through by name, by when you played them, or by what's ready.
* OK on a cover opens the game's page. A game that isn't on the PC is dimmed, and its page opens Steam there so you can put it on.
* A Steam Family game that others are playing every copy of says so. **Check again** asks again, and **Play anyway** starts it all the same.

A game also has to be in the list of Rubylight or Sunshine to be played from here. Rubylight puts Steam's games in it by itself. For the ones that aren't Steam's, turn on **Stream my non-Steam games** in the plugin's panel. It keeps the ones that are on the PC in Rubylight's list, and leaves out those Unifideck shows but hasn't installed.

Only a TV that's paired with the PC is told any of this.

If the PC is asleep, OK wakes it. That needs the PC to allow waking over the network, and works best if its address never changes: reserve one for it on your router. If you move the PC to a cable, have it on once while you're in Harbour, so that Harbour knows to wake it that way.

It's best to have the PC and the TV on the same network. If your router keeps them on separate ones (VLANs), Harbour can't find the PC by itself, so type its address on the phone page. Waking may then only work for a few minutes after the PC goes to sleep, until the router forgets where it is.

### Controllers

Pair them with the TV in its own settings, under Remotes and accessories.

* Each one is a player of its own, so games for two or more on one sofa work as they would at the PC.
* Whoever presses OK on the game is player 1. The others follow in the order the TV has them.
* Another can be switched on at any time and joins as the next player. If one drops out, its place is kept for it.
* Rumble goes to the controller it was meant for.

### While you play

Tap the Home button on any controller for Steam's own menu. Hold it, or press Back on the remote, for Harbour's. Start, Select and both bumpers together bring it too, for a controller whose Home button the TV keeps for itself.

* **Controllers** says who is which player. OK on one makes it a mouse, for a launcher that needs one, and OK again changes it back.
* **Picture** changes the resolution, how much data it uses, and the sound.
* **Statistics** says in the corner how well the picture is getting through.
* **Leave it running** goes home with the game still open. Its card then says so, and OK goes back to it.
* **Close the game** closes it on the PC. Anything not saved is lost.

The Home button on the remote goes home and leaves the game running too. Cards for a reader don't play over a game.

If the connection drops, the game comes back by itself. A PC that has been put to sleep in the middle of one is left asleep, unless you choose **Try again**.

### Picture and sound

Under **Gaming PC**: resolution, 60 or 120 frames a second, data, HDR, and stereo or surround. It starts with what suits the TV, at 60 frames a second in stereo, with HDR off. If games stutter, a network cable to the PC helps more than any of these.

### The TV's game mode

A TV in game mode answers the controller sooner. Harbour asks Android for it, which is enough on some TVs. Two kinds need more, and have **TV's game mode** under **Gaming PC** in the TV's settings:

* **Philips:** the TV shows a code, which you type into Harbour once. Harbour then picks the TV's picture for games while one is on, and **Picture after a game** when it ends. The TV remembers one picture for HDR and one for everything else. If a game ends too suddenly to put the HDR one back, the next HDR film does.
* **NVIDIA Shield:** turn on **Network debugging** in the Shield's **Developer options** first. The Shield then asks whether to allow debugging: tick **Always allow**. Harbour uses it for one thing, which is adding itself to the Shield's list of games as one starts and taking itself off as it ends. The TV connected to it needs an automatic game mode, turned on.

## Your apps

* Hold OK on an app to move it, remove it from the row, change its picture, or see its Android settings.
* **Choose apps**, at the end of the row, lists everything installed. Tick the ones you want.

Each person has their own row, and choosing apps for one changes nobody else's. Until someone changes theirs, it is the row the TV had before. The most used come first until you change something. After that the order is yours, and an app you install later joins the end, except on a child's.

### Their pictures

Harbour can use an icon pack: any app that shares its icons the way other launchers expect, such as Projectivy's. Choose one under **App pictures** on the phone page and every app it knows changes. An app it doesn't know keeps its own picture.

For a single app, choose any picture from the pack, or send one of your own from the phone. On the TV, hold OK on the app, then **Change its picture**. The likeliest come first, and **All icons** finds any of them by name, so an app the pack has never heard of can wear another's. That app then keeps it whichever pack you use. Pictures are for the whole TV, not for one person.

## The TV's inputs

The TV's HDMI inputs are a row under your apps, in the TV's own order, with the names you gave them in its settings. Each says whether something is on. OK switches to it, and Home brings Harbour back. Search finds them by either name. A box plugged into a TV, such as a Shield, has none, so the row isn't there.

## Pictures

Film and series lettering comes from Silo and channel badges from Silo or Harbour channels. Black lettering is turned white so it shows, and a black badge gets a light plate. Where there is no picture the name is shown.

## Left alone

1. While you're choosing, stopping on a film or show puts another picture from it behind the cards.
2. After 10 seconds everything dims where it is, and the picture behind it brightens. Behind Live TV and Apps, aerials play if they are on. Any button brings it all back and does what it always does, except Back, which only brings it back.
3. After 3 minutes the screensaver starts, unless you're on the page of a song that's playing. Left and right go through the pictures. Any other button ends it, and Harbour asks who's watching. The moon at the top of the home screen starts it straight away.

The gear at the top, then **Backgrounds and screensaver**, changes both times and whether films and shows bring their own pictures: for everyone, only for a child, or for nobody. So does the phone page.

Android has a screensaver of its own as well, one for the whole TV. It starts when any app is left alone for as long as the TV's settings say, over something paused too, but not over something playing. If that one is a different app and starts sooner, it is the one you see on Harbour's home screen as well.

It can be Harbour, which is set up below. Then it shows the same pictures wherever you are and has the same buttons: left and right go through the pictures, and OK or Back goes back to what was underneath. Play goes back and carries on with what was paused. If the home screen was already resting, it goes on from the same picture.

## Your photos as the screensaver

Connect Immich on the phone page and pick what may be shown: On this day, Favourites, albums and people. Works with Immich 2, 3 and 4.

Make the API key in Immich under Account settings, API keys, with only these permissions: `asset.read`, `asset.view`, `album.read`, `person.read`, `memory.read`. Harbour cannot change or delete anything with it, and sends it only to the address you typed.

* Photos appear in Harbour's screensaver, and in the TV's own if you make that one Harbour too. Each one drifts and grows or shrinks very slowly, unless animations are turned off in the TV's accessibility or developer settings. They give way to a landscape when the menus come back. The time, date and temperature outside sit beside them.
* The TV keeps up to 300 screen-sized copies, so nothing waits for the server. Each day the ones that have been shown make way for others, and none comes round again until nearly all the rest have been. A photo removed in Immich is off the TV by the next day. Unpicking an album takes its photos off at once.
* Archived and locked photos are never asked for. Videos are skipped.
* Before Immich 3.2, an album search leaves out photos that other people added to a shared album.

To use Harbour as the screensaver in every app, pick it in the TV's screen saver settings, or:

```sh
adb shell 'settings put secure screensaver_components dev.sysmoon.harbour/.bg.Screensaver; settings put secure screensaver_enabled 1'
```

## Who's in the scene

Pause something in Harbour, press Up twice, and whoever is in the scene comes first, apart from the rest of the cast. It works without pausing too, and then takes a moment longer. Immich's machine learning, which finds the faces in your photos, finds them in the film too, and Harbour compares them with Silo's photos of the cast. Nothing leaves your home, and nothing is added to Immich.

1. Open port 3003 on Immich's machine learning container. In Docker Compose, put `ports: ["3003:3003"]` under `immich-machine-learning`. It has no password, so keep it to your own network.
2. If the TV is on another network from that machine, let it through to that port as well.
3. On the phone page, under **Immich photos**, type the address under **Who's in the scene**.

* It goes by faces, so it can't tell when nobody is facing the camera. The few seconds before the pause are looked at as well, which makes up for most of that.
* It only knows people Silo has a photo of. In a series, that leaves out guests.
* While something plays, a small picture is kept every few seconds, in memory only. They are sent when you pause, or open the cast, and not otherwise. Cartoons are left alone, and so is anyone who's only heard.
* Some TVs can't copy some films, most likely in HDR or Dolby Vision. Then Silo's own small preview pictures are used, which know fewer people.

## What you know them from

You recognise a voice, but what you know it from isn't in your library. Press OK on someone under Cast, and Harbour shows what they're best known for, best known first, and then whatever else you have with them in it.

1. Make a free account at [themoviedb.org](https://www.themoviedb.org), then look under **Settings**, **API**. It gives you a short API Key and a long API Read Access Token. Either one works.
2. On the phone page, under **Silo**, type it under **What people are known for**. It's tried there and then, so a mistake shows at once.

* A white play badge means it's in your library, and a gold tick that you've seen it. No badge means you don't have it: OK says what it's about, and you can request it if Silo lets you.
* A series of films takes one place, and OK opens it. TMDB doesn't say which films belong together, so Harbour goes by their titles and by who the person was in them.
* TMDB doesn't say what people are known for either. Harbour goes by how many people have rated each thing, and how high on the bill they were. Being in a show for years counts for a lot, and so does a whole series of films. Being on something as themselves doesn't count.
* TMDB is only asked when you press OK on someone, and only told who. The posters of what you don't have come from TMDB too. What it says is kept on the TV for a month, so the next time is immediate.
* If TMDB takes more than four seconds, you get what's in your library, as you do without a key. A child's profile always does.

This application uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.

## Setting up another TV from this one

With Harbour on both TVs, and debugging allowed on both, choose a long random key and use it once:

```sh
KEY=$(openssl rand -hex 24)
adb -s <new tv> shell content call --uri content://dev.sysmoon.harbour.setup --method receive --arg $KEY
adb -s <old tv> shell content call --uri content://dev.sysmoon.harbour.setup --method send --arg <new tv address> --extra key:s:$KEY
```

The old TV sends its settings straight to the new one over your network, encrypted with that key: Home Assistant, cameras and doorbells, Immich, Scryer, music, its skin, and how backgrounds look. The new TV listens for three minutes, for one sender. Silo's sign-in can't be shared between TVs, so the new one asks Silo for its own and the old one approves it. Live TV comes from Silo, so all it needs is Harbour channels' address and PIN on its live TV page. Each room keeps its own controls.

Everything on the phone page can be done the same way, for example:

```sh
adb shell "content call --uri content://dev.sysmoon.harbour.setup --method do --arg '/api/room {\"room\":\"Kitchen\",\"chips\":[\"light.kitchen\"]}'"
```

Only the TV's own command line may use these. Other apps can't, and saved keys and tokens are never shown.

## Keeping it fast

* A button press is arithmetic and one redraw. Nothing on that path touches a disk or a network.
* Backgrounds are shown only from files already on the TV. New ones download while the remote has been still for a few seconds and Harbour is on screen, or overnight. A button press pauses them; opening an app stops them.
* A film's picture is looked for once, in the background, and kept. It has to be at least 1920 by 1080, and Harbour measures how sharp it really is, as a small picture that has been stretched can say it is any size. If the first isn't sharp it looks at a few more and keeps the best. The background only starts to change half a second after you stop moving, and stays as it was if the picture isn't ready.
* The film player starts asking Silo how to play something while its screen is still opening, and gets a line open to the server before there's anything to fetch. Chapter pictures are fetched once the film is well under way, or when you ask for them. Who's in it is only looked up when you open the chapters or the menu.
* Skips land on the nearest whole picture in the film, when there is one within a few seconds, so there is nothing to work through before it can be shown. In films with subtitles inside, the library's own list of those pictures has the subtitles' places mixed in with them; Harbour takes them out. Only subtitles you've chosen are read at all.
* The first time anything is drawn costs a TV's graphics chip several times what it does after that. So the home controls are drawn once, too faintly to be seen, when nobody has pressed anything for a moment, and the player's while the film is still on its way.
* A skip hangs up on what was being fetched instead of waiting for it, and the next piece comes down a line that was opened when you pressed the button.
* Each update tells Android which parts of Harbour to get ready as it goes on, as the Play Store does. Otherwise a new version would be slower to open until Android got round to it, some night soon.
* Aerials play on their own video layer behind the menus, wait until the menus have dimmed, and are let go before another app opens.
* A channel behind the menus has that same layer. What to play is looked up a quarter of a second after you stop, and it starts at half a second, so going along a row opens nothing. Leaving one drops its stream at once but leaves its last picture where it is until you've stopped, so the cards have the graphics chip to themselves while they move. Looking it up has a thread of its own, so nothing you press waits for it. Only a few seconds of it are ever held in memory, and its sound isn't even decoded.
* If aerials slow the menus on a TV, Harbour goes back to photos there by itself. If channels do, it turns them off and says so.
* The phone page shows the measured time from press to picture.

Backgrounds use at most 700 MB, or a tenth of the free space if that is less. If that isn't room for five aerials it makes do with what fits, and changes one a day.

## Backgrounds

| | Source | Rights |
|---|---|---|
| Your photos | Your Immich server | Yours; kept in the app's private storage |
| A child's scenes | Drawn for Harbour, in `art/scenes` | Part of this project |
| Films and shows | Other pictures Silo finds for each title, fetched from TMDB and TheTVDB. Harbour has to be signed in to Silo as an administrator to be told of them, and changes nothing there | Their makers'; kept in the app's private storage |
| Landscapes | Wikimedia Commons, featured landscapes | Free licences; the credit is shown on the resting screen |
| Aerials | [AerialCommunity](https://github.com/glouel/AerialCommunity), by Joshua Michaels and Hal Bergman | Given for use with the Aerial screensaver project |
| Aerials | [AerialShots](https://github.com/RobinFrcd/AerialShots), by Robin Fourcade | Given for use with the Aerial screensaver project |

The aerials are fine on your own TVs. Check their terms before giving this app to anyone else.

Fonts: Outfit and Inter, and Fredoka and Nunito on a child's screen. The other skins have Manrope and Hanken Grotesk. All are under the SIL Open Font License (`app/src/main/assets/FONTS-OFL.txt`), which also says what was changed in them.

## Build

Needs JDK 17 or later, Gradle 8.14 and the Android SDK (platform 35), with its NDK 27.2.12479018 for the game streaming.

```sh
gradle :core:test :app:testDebugUnitTest :app:assembleRelease
```

* `core`: everything that can be tested without a TV, including navigation, rotation, and Home Assistant and Silo messages.
* `moonlight`: the game streaming, from Moonlight for Android. See [moonlight/README.md](moonlight/README.md).
* `app`: the screens and the parts that talk to Android. Tests leave pictures of each screen in `app/build/screens`; set `HARBOUR_SCENE` to a picture to see one behind them.

### Releases

Raise `versionName` and `versionCode` in `app/build.gradle.kts` and add the version to `CHANGES.md`. When that reaches `main` and the tests pass, GitHub publishes it as a pre-release, which only TVs that asked for new versions first are offered. Once you're happy with it there, edit the release on GitHub and untick **Set as a pre-release**: every TV is then offered that same build.

Every build must be signed with the same key to install over the last. The key isn't in the repository. GitHub Actions reads it from the `HARBOUR_KEYSTORE` secret (the keystore file in base64), and a build without it uses your own debug key.

## Licence

Harbour is free software, under the [GNU General Public License version 3](LICENSE). Anyone can use it, change it and pass it
on, as long as whoever they pass it to gets the source and the same rights. Its game streaming is
[Moonlight](https://moonlight-stream.org)'s, which is why: see [moonlight/README.md](moonlight/README.md).

Finding sport other than football, asking for catch-up the second way and noticing a frozen picture came from
[Tellie](https://github.com/BluneDev/Tellie), and through it from [IMD TV](https://github.com/majorleeevil/imd-tv)
(Copyright 2026 Jonathan Whittall). Both are under the same licence.
