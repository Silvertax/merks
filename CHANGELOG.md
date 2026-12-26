# Changelog

What changed for users, per version. When a GitHub release is created with an empty description, the Build workflow fills it in from the section of that version.

## 0.32.0

Calendar files (.ics) find their way into Merks from everywhere, and bring their reminders along.

### New

- **Reminders from the file**: where a calendar file says when to remind, Merks does it then, to the minute, for a whole day too ("on the day itself at 9:00"); only what would wake you at night comes the evening before or in the morning. It shows on the page where you check the dates, with a switch that leaves it to the times in your settings instead.
- **Settings → Calendar → "Open a calendar file"**, for those who look for it there.
- **"Select all"** above a long list of dates: take a whole calendar, or untick everything and pick a few.

### Fixed

- **Merks was not always there to be chosen** for a calendar file: some apps pass it on as "some data" or under a name of their own. Now "Share" and "Open with" offer Merks for all of them, for several files at once too, and the file picker shows them all.
- **Files that were turned away are read**: ones that leave out the usual first line, that an older program wrote, or that are packed in an archive, as Google Calendar hands out its calendars.
- **Times in some invitations from Outlook** were one hour late, in summer two: a time zone called "(UTC+01:00) Amsterdam, Berlin, Bern" was taken for UTC. Time zones a file describes itself are understood now, too.
- **No date is missing**: dates listed one by one, tasks with a day, and a first date that is not part of the series. A series that goes by the clock of another country comes as its dates, each at the right time.
- **Whole days stay whole days**, also when they are written as midnight to midnight in another time zone.
- **Merks says what is the matter**: that everything in a calendar file is over, or that it cannot read this kind of file, instead of "No date found" or "The photo could not be opened".
- **A series that reminds further ahead than its dates are apart**, two weeks before in one of every week, left out some of its reminders. Now each of them rings.

## 0.31.0

The month at a glance, and settings that all look alike.

### New

- **The month**: tap the date at the top, or swipe down on it, and the month unfolds, with a dot under each day for what is on it, in the colour of what it is. Tap a day to see what is on it and what comes after. A swipe to the side goes on to the next day or the next month; the name of the month, "Back" or a swipe up folds it again.
- **Add on a day**: with a day chosen, what you say or type goes on that day, unless you name another. On a free day, a tap on "Nothing planned" opens the form for it.
- **Each date of a series**: in the month a series is on every one of its dates, and the details of one can leave out just that date, however far ahead it is.

### Changed

- **The settings look alike on every page**: a symbol in front, the name, and one line below it that says what is chosen or what the setting does. What else there is to know stands once below the group. What does not apply is not there, instead of pale.
- **Colours and mascots** are shown as large dots and pictures in line with their names, and the one chosen stands in front of its setting.
- **AI**: the page says first whether it is on and how the last request went. Key and model are kept as you type them, without a button.
- **Appointments from the screen** has a page of its own, with a tick on each way that is set up.
- **Pauses while speaking**: a sentence above the slider says how long Merks waits.
- **Restoring a backup** asks with two choices that each say what they do.

### Fixed

- A long word in the title of a question was broken in very large print.
- Dates in headings stay in one piece where a line ends.

## 0.30.0

The rest of the app in the look of the settings and forms of 0.29.0, laid out like a calendar.

### Changed

- **The list reads like a calendar's schedule**: the day in front, its weekday above the number and today's in a circle, and behind it a block for each entry in the colour of what it is: appointments in the app's colour, reminders in amber, birthdays in rose, what is ticked off in grey. What comes next stands on top in full colour. Twice as much of the list fits on the screen, in large print too.
- **Header, tabs and buttons take less room**: today in one line, the tabs as tiles, and "Speak" beside "Photo", "Type" and "File". In large print "Speak" has a line of its own.
- **The details of an entry** are laid out like the form: what it is in large letters, then a row each for when, how often, the reminders and the note. "Done" is at the top; "Change by voice", "Edit", "Share" and "Delete" stay in sight at the bottom.
- **Speaking**: what was understood, saved or found shows as a block with its day, as in the list, instead of a line of text.
- **Photos**: the dates read show as blocks to tick, under their day, and "Save" is always in sight at the top.
- **Widgets**: "All in one" and "Up next" show the day and the blocks as the app does, and list as many of the coming entries as fit, up to six instead of three. In the notes widget each note has a tile.
- Questions, pickers and lists to choose from have the same colours, letters and round corners as the rest.
- With the phone held sideways, speaking and photos have the words on one side and the buttons on the other.

### Fixed

- Ticks, sliders and progress bars were amber instead of in the app's colour.
- An appointment that goes on since yesterday stands under today, in the list and in the widgets.

## 0.29.0

### New

- **Another kind while typing**: "Appointment", "Note" or "Birthday" below the title says what a new entry is to be, and a tap changes it. What is written stays.
- **An end some days later**: an appointment with a time can end on any day, such as Friday 6 pm until Sunday noon. Its day and its time are picked each on its own.

### Changed

- **Tidier settings**: first only what they are about, a few names on one screen; a tap opens the page with just those settings. The hints are shorter, and the first page says whether the AI is on and whether there is a new version.
- **A new form for appointments**, laid out like a calendar's: the title large on top with "Save" always in sight, and below it a row each for the day and the time, the end, how often it comes back, the reminders and the note. "All day" is a switch. The reminders are listed one by one, each with a cross to take it off. What is not there yet asks to be added.
- **The same for birthdays**: the day with how old someone turns beside it, the year of birth, the reminders with their time of day, and room for a gift idea.

### Fixed

- An appointment that goes on for days (Friday 6 pm until Sunday noon) was cut short when it was moved by typing, and one of exactly 24 hours lost its end.
- When typing, a wedding anniversary or another yearly day showed the reminder times for appointments instead of those it has, the ones for birthdays.

## 0.28.0

### New

- **The year of birth can be added later**: tap a birthday and then "Add year of birth". "Edit by typing" now has a form made for birthdays, with the name, the day, the year of birth and the reminder, and says how old someone turns. By voice it is "born in 1946" or "turns 80". Said, typed or photographed once more with its year, a birthday that is there already gains the year instead of being there twice.
- **Birthdays have reminder times of their own**: Settings → Remind me of birthdays, from two weeks ahead to the day itself, and the time of day. They go for everything on the birthdays tab, "Remind me of grandma's birthday" included; what is set for appointments no longer applies there. Until something is chosen, they are the times set so far.
- How old someone turns is said wherever the birthday is: in the lists, the widgets and the reminder, and when it is shared or asked about.

### Changed

- **Large display size and large print**: the list on the main screen keeps the most room, titles and buttons get a little smaller rather than being cut short, no word is broken in the middle any more, questions are shown in full, and the small card for speaking is less high.
- The reminder of a whole day says "on the day itself", not "1 hour before".

### Fixed

- **Widgets on phones with large icons, a large display size or large print**, such as a Pixel 7 Pro: "All in one" now has both lanes with all of its buttons as soon as it is two rows high; before, it could stay with one lane however large it was made. Every widget measures what fits into it, and follows at once when the size of the print is changed.
- On Android 16 and later the notes widget could show the old notes below the new number.
- With an AI key, the year of birth said with a birthday is no longer lost.
- A birthday on February 29 comes every year, also without the year of birth.
- "Undo" on an older notification no longer deletes the entry when another one was changed since.

## 0.27.0

Merks was gone through from end to end: speaking, typing, photos and files, reminders, the calendar, widgets and backups, on small and large screens, sideways, in large print, in the dark, in German and English.

### New

- **Several at once**: "Tomorrow at 10 dentist and the day after at 3 hairdresser" becomes two entries, spoken, typed or shared; so do "pills at 8 am and 6 pm" and "Mondays and Wednesdays at 7 yoga".
- **Whole sentences** become short titles: "Remind me that I have to be at the dentist tomorrow at 10" is saved as "At the dentist", "Morgen um 16 Uhr hole ich die Kinder ab" as "Die Kinder abholen". A greeting, a "please" or "put it in my calendar" is left out. "Remind me tonight that the bins go out tomorrow" rings tonight.
- **Timers**: "Set a timer for 10 minutes for the eggs".
- **Ask Merks**: "What's on tomorrow?" or "When is my dentist appointment?" is answered instead of saved.
- **Its own reminder times** for an entry: "remind me two hours before", or pick them when editing.
- **More to change by voice**: "delete it", "it's off this week" (one date of a series), "until 5 pm", "remind me a day before". When editing by typing: the end or last day, and the last day of a series.
- **More rhythms**: "every first Monday of the month", "the last Friday of the month", "until the end of March".
- **Lists of birthdays**: "Photo" and "File" in the birthdays tab read a list as birthdays. With the year of birth, Merks says how old someone turns.
- **Whole calendar files** (.ics), such as a year of refuse collections: every date comes in, one row for each name to tick or leave out at once. Before, all after the 40th date was missing.
- **The calendar app and Merks stay together**: an appointment moved or renamed there moves here too; one deleted there is asked about.
- **Restoring a backup** can also "Only add" what is missing.

### Changed

- **Main screen**: deleting can be undone, and of a series a single date left out; a reminder that rang is ticked off on its card; a swipe changes the tab; sideways, the buttons stand beside the list; notes have no symbols any more, so their text gets the whole width.
- **Days and times**: many more ways to say a day or a time ("ten past eight", "in half a year", "Easter Monday", "viertel acht"), and the half of the day that fits (the dentist at 7 is in the morning). Pills, alarms and chores ring on time instead of an hour ahead.
- **Photos and files**: what is in Merks already is not ticked again, and two appointments at the same time are seen before saving.
- Typed text and dates found are not lost by leaving without a question.
- Widgets in very large print still say what comes next and when. Everything to tap has a name for screen readers.
- The AI key stays out of Android's own backup.

### Fixed

- **No reminder gets lost**: those due while the phone was off, or while a battery saver had stopped Merks, are shown on the next start; one not ticked off stays in the list instead of vanishing after an hour; a notice says when the phone keeps reminders quiet.
- On a new phone and after restoring a backup, links to the phone's calendar are checked, so nobody else's appointment is changed or deleted. A backup is restored completely or not at all.
- Changing an appointment keeps what was added to it in the calendar app, such as a place or guests.
- Whole days stay on their day in another time zone.
- Speaking survives turning the phone, and works offline when the internet is gone.
- On small phones and in large print nothing is cut off any more.

## 0.26.1

### Fixed

- **A receipt's own date is no appointment**: a postal receipt or a till receipt shows when it was printed, and when its time was misread on the thin paper ("15.36", "1S:36"), the day alone was taken for an appointment for the whole day. Dates after a long number on their line ("12345678 1234 21.12.26"), and dates up to today on anything that says it is a receipt ("Beleg", "Quittung", "Kassenbon", "receipt"), are left out; a date ahead, such as a return deadline, stays. The AI is told the same. So "No date found" offers "Save as a note" for such photos again.

## 0.26.0

### New

- **Photos and files as notes**: what a photo, a picture or a PDF says can be kept as a note, e.g. a postal receipt or a parcel slip, which have no date for a calendar. "Save as a note" is offered when no date was found, "Save as a note instead" next to the dates found, and in the notes tab "Photo" and "File" make a note straight away. The note gets a title and the text worth keeping: the lines that are plainly words and numbers (scraps of logos and of what shows through thin paper stay out), or with an AI key a short summary of what it is and its numbers, names and dates. Both can be changed before saving; the whole text read stays with the note as where it came from.
- A note with a text of its own, as a photo kept as a note has, can have that text changed with "Change in writing".

### Changed

- When neither the AI nor the phone finds a date on a photo, the text the phone read can still be shown.

## 0.25.0

### New

- **Adding goes where you are**: "Speak" and "Type" in the notes tab make a note, also with a day in it; in the birthdays tab they make a birthday. Say or write whose it is and the day ("Ronny February 14"): it becomes "Ronny's birthday", every year, for the whole day, also without the word "birthday" and when a time was said. Without a day or a name, Merks asks again. The typing screen there has only what fits: no day for a note; for a birthday the day, but no time and no rhythm.
- **"Make it a birthday"** in the details of a single whole-day entry: every year from now on, in the birthdays tab. For days that went in as an appointment because they were not said to be birthdays.
- **Dates in words**: "am ersten Februar", "zehnten Juli", "the first of February", "February first" are read as dates, and in German "am 1.2" without the last dot.

### Changed

- A yearly entry that names such a day anywhere counts as a birthday ("Geburtstag Mia Schmidt aus Berlin"), and so does a yearly reminder on the day ("Remind me of Anne's birthday on May 5").
- Birthday titles lose words left over from the sentence: "Am 12. Mai hat Peter Geburtstag" is saved as "Peter Geburtstag", "It's Tom's birthday on May 5" as "Tom's birthday".

## 0.24.1

### Fixed

- **The app no longer closes when an empty tab is opened**: with appointments in the list, tapping "Notes" without any notes, or "Birthdays" without any birthdays, made Merks close. Now the tab says what goes into it, as intended.

## 0.24.0

### New

- **Tabs on the main screen**: "Upcoming", "Notes" and "Birthdays", each with how many are in it. Notes have a tab of their own and no longer sit at the end of the list, so they need no scrolling to. Birthdays, wedding anniversaries and other days that come back every year are in the birthdays tab, sorted by when they come next, under the name of their month, with how long until then ("In 5 days"); among what is coming up they show only in their last week. Birthdays taken over from the phone's birthday calendar count too. The share button sends what the tab shows. Something added while the app was away (spoken, from a widget) is shown in its tab when the app comes back.
- **Notes widget**: all notes at a glance, newest first and scrolling when there are many. A tap on a note opens it in the app, anywhere else opens the notes tab; the microphone speaks a new note, which stays a note even with a day in it ("Notiz:" in front is left out).
- **"Up next"** in the widgets and the notification goes by the same week: a birthday far off is not what comes next.
- **"Visible to other apps"**, below "Merks as the calendar": Merks keeps a calendar of its own, "Merks", on the phone, not in the Google account, so widgets, a watch or apps like Shima, which read the phone's calendars, show the appointments. Other apps can only read it; what changes in Merks changes there. It belongs to a "Merks" account in the phone's settings (no password, nothing to sign in to), and it goes when switched off or when Merks is uninstalled. In the usual setting the appointments are in the phone's calendar anyway.

## 0.23.0

### New

- **Change by voice, anything at once:** "New time" in an entry's details is now "Change by voice", and so is "Change" on the confirmation. One sentence says what is different: another day or time ("Friday at 10", "at 3 pm" keeps the day, "Monday" keeps the time and the length), "an hour later", another name ("call it window cleaning", "not Zahnart but Zahnarzt"), something for the note ("note: bring the insurance card", or just "bring the insurance card"), how often it comes back ("every year", "just once"), or another kind ("as a reminder", "all day", "as a note"). What is not mentioned stays as it was; words that say none of these become the new name. While speaking, Merks shows what it understood; "Undo" puts everything back. With an AI key, the AI reads the change.

### Changed

- **The details of an entry, redesigned:** what kind it is at the top with a close button, the title and the date large, the note in a box of its own, and where it came from in one quiet line (the words only when they add something to the title). What can be done with it is a list of plain rows instead of five crowded tiles: "Change by voice", "Edit by typing", "Add a note by voice", "Share", and "Delete" in red; "Done" below, across the whole width.

## 0.22.0

### New

- **Import appointments** (Settings, or the button on the empty list): the coming appointments of Google Calendar and the other calendars on the phone come into Merks in one go, birthdays included. Merks lists the calendars with how many new appointments each has; Google's holidays and week numbers are not ticked at first. A series stays a series: a weekly one on several days becomes one series per day, one with an end keeps its last day, and one Merks cannot repeat (the second Tuesday of the month) comes as its dates in the coming year. Merks only reads those calendars: nothing there changes, and the copies never go back into them, also when edited in Merks. Done again later, it brings only what is new.
- **"Repeat" when editing:** how often an entry comes back can be picked by hand: never, daily, on weekdays, weekly, every 2 weeks, monthly or yearly.

### Changed

- **Birthdays come back every year** without saying so: "Grandma's birthday on March 3rd", "Mum's birthday is on May 5th", wedding anniversaries and name days become yearly. A party or a present for one, a round number ("Grandma's 80th birthday") or a time stays a single date. This also works when the day is picked by hand.
- A series can have an end ("weekly until January 19, 2027"); it then leaves the list after its last date.
- Reminders are set for the coming 30 days and looked at again every night, so a calendar with many hundreds of appointments does not run into Android's limit of alarms for an app.

## 0.21.1

### Fixed

- **The long press on the bar at the bottom now opens Merks** (rooted phones, module `merks-screen-search.zip` v4): the module of 0.20.0 only reached the launcher, while the system went on opening Circle to Search. Now the system itself starts Merks. It works right after installing the module; restart the phone once to keep it. The module's "Action" button shows what is in place.
- Updates of the module now show up in the root manager (KernelSU, Magisk).

## 0.21.0

### New

- **Read the screen with a gesture, without root:**
  - **as the digital assistant** (Android 12 or newer): with Merks chosen as the digital assistant app, holding the power button, swiping up from a bottom corner or holding Home reads the screen. Merks neither listens nor answers; the phone's speech recognition stays its own.
  - **with the accessibility shortcut** (Android 11 or newer, not in the Google Play version): holding both volume keys or tapping the accessibility button reads the screen, and the assistant stays as it is. Merks takes a picture of the screen only then and gets nothing else.
- **Settings → Appointments from the screen** lists every way there is on the phone, shows which are set up and opens the page of the system where each is switched on.

## 0.20.0

### New

- **Appointments from the screen:** share a screenshot of a chat, a mail or a web page with Merks, and it reads the appointments on it. The status bar and the navigation bar are left out, dark mode is turned light for reading, and the time beside each chat message is not taken for an appointment. A message such as "Can you make it Friday at 3?" is understood like something said. The title is whose chat it is or who sent the mail, and each entry keeps the message its date came from.
- **Read the screen with a long press on the bar at the bottom** (rooted phones with Android 15 or newer): with the module `merks-screen-search.zip` from the release, for KernelSU or Magisk, the long press that starts Circle to Search starts Merks instead, with a picture of the screen. Settings → Appointments from the screen shows whether it is set up; the README says how.

### Changed

- With an AI key, the AI is told when it sees a screenshot, so it leaves out when messages were sent and names who an appointment is with.
- A weekday alone ("Friday, …") is no longer taken for the title of a letter or card.

## 0.19.0

### Changed

- **Weekly plans with highlighter marks, read without an AI key:** the phone now tells marked from unmarked by how the colour behind a title differs from the paper right around it, instead of counting coloured pixels. So a pale yellow highlighter on yellowish paper under a lamp counts, a green one as well, and unmarked courses in warm light are no longer ticked by mistake.
- **The others under a heading of their own:** shown with "Show more", the unmarked dates of a plan follow the marked ones under "Other dates, not marked", without ticks, instead of mixed in by date.
- **Marked cells without a time** ("House meeting, bring your ID") become an all-day entry on their day. Unmarked ones are left out as before.

### Fixes

- **A plan whose row of weekdays was lost** when read as a page was taken for a letter and its dates were missing. Very many times, or a weekday with many times, now lead to the plan reading, word by word, which finds the weekdays itself.
- **The calendar week misread** ("KWS48", "Kw5O") is still the week, so early appointments that are already over are left out instead of moved to next week.
- **An end with a digit misread** ("09:15-16:30" for 09:15-10:30), read unsurely or far longer than the plan's other appointments, takes what the reading as a page has. An hour with its 0 misread ("67:30") is 07:30.
- **Rooms and remarks tidied:** a lost space ("RaumB12") is put back, "2i." is "Zi.", and a room read once with an S and once with a 5 takes the spelling the plan has more often.
- **Photos lying on their side:** a photo taken flat over a table that was saved sideways or upside down gave only scraps without an AI key. When nothing but scraps is read, it is turned a quarter each way and then half, and read again.

## 0.18.0

### What's new

- **Two appointments at the same time are pointed out:** when a new or moved appointment overlaps another one, Merks says so right away: on the confirmation after speaking, in the notification, while typing or moving it, and in its details, e.g. "At the same time: “Dentist” at 10:00 AM". An appointment without an end counts as an hour long; whole days, reminders and notes are left out.
- **Seeing what was understood:** while you speak, the day and time understood so far show below your words, before anything is saved. When typing, the words read as day and time are marked in the text; "Keep as text" leaves them in the title instead ("Monday meeting notes").
- **Faster to start:** a "Speak" tile for the quick settings (Settings → Speak from the quick settings), and a long press on the Merks icon offers Speak, Photo, Type and File.

### Changed

- **The main screen at a glance:** at the top it says what day it is. What comes next stands first, a little bigger, with how long until it ("in 2 hr", "Tomorrow"). Each card shows the time big on the right; the small line below the title only says what the date tile and the time do not, e.g. "All day" or a series with its arrows.
- **Details from below:** tapping an entry opens a sheet from the bottom with the title, the time and the note in big letters, a row of big buttons with a symbol each ("New time", "Note", "Edit", "Share", "Delete") and "Close" and "Done" at the bottom.

## 0.17.2

### Changed

- **A tidier main screen:** below the big "Speak" button there are now three equal tiles, "Photo", "Type" and "File", each with its icon above its name, instead of a large photo button and loose lines of text. In mixed colours each tile has its own colour.
- **"Put on the home screen" moves aside once used:** it stays below the tiles until a Merks widget is on the home screen; after that it is in the settings (under Appearance), with the same cards to choose from. The list gets the room.

## 0.17.1

### Changed

- **"Put on the home screen" as cards to tap:** the widgets to choose from are now cards, each with its icon, its name, what it does and a plus, under a line that says to tap one, with "Cancel" below. Before, the choice looked like a block of text rather than something to pick. In mixed colours each card has its own colour.

## 0.17.0

### What's new

- **Type it in:** new entries can now be typed as well as spoken. "Type it in" in the app asks what it is and when: pick the day and the time, or simply write them into the text as you would say them ("Friday 3 pm hairdresser"). Merks reads the text like speech and shows the day and time it understood while you type; it saves the title without them. A note can go with an appointment; without a day the entry becomes a note. In the details it says "Typed:".
- **Pauses on a slider:** "Pauses while speaking" in the settings is now a slider, in half seconds from 0.5 up to 20 seconds. All the way left it is off: then the recording ends only with "Done speaking". What was chosen before stays as it was.

## 0.16.1

### Fixed

- **Entry details with a long text:** an entry read from a photo or a file keeps the words read from it. When they were long, they took all the room in the entry's details and pushed "Delete", "Close" and the other buttons off the screen, so the entry could not be deleted. The text now scrolls together with the buttons, "Delete" and "Close" always stay in view, and the words read show four lines until tapped.

### What's new

- **A tick for everything under "Notes":** every entry without a date can be ticked off the list, not only spoken notes.
- **Text taken out:** with all the text taken out in "Edit by typing", saving now asks whether the entry should be deleted.

## 0.16.0

### What's new

- **Notes go with one tap:** a note without a date now has a tick on its card in the list. One tap takes it off the list, and "Undo" brings it back for a few seconds, in case the finger slipped. Before, a note could only be removed by opening it and tapping "Delete".

## 0.15.1

### Fixed

- **All in one widget in two low rows:** on home screens with low rows, as on many Xiaomi phones, or in larger print, a widget two rows high showed only the single row with the round buttons and left half of it empty. It now shows what comes next over the long buttons with "File", a little closer together.
- **Up next widget in large print:** with the print at 130 % or 150 %, the last line beside the date tile could be cut off by a few pixels on Android 13 and older. It now gets the room it needs.

## 0.15.0

### What's new

- **The mascot on the widgets:** with a mascot chosen, it now sits on the "Speak" button of the widgets ("Speak" and "All in one") in place of the microphone: a tap on it and Merks listens. In its own colours, the button keeps its size. Under the mascot in the settings, "Also on the 'Speak' button of the widgets" switches it off again; the widgets change right away.

## 0.14.0

### What's new

- **Mascots:** a little pixel friend for the app, to choose in the settings under "Mascot": cat, owl, fox, hedgehog or seal (or none, as before), drawn in 32 x 32 pixels so each is easy to tell. It sits in the header of the list, or big in place of the logo when the list is empty; it breathes and blinks, listens along while you speak and jumps for joy when something is saved. A tap makes it cheer too. The choice goes into a backup as well.

## 0.13.0

### What's new

- **Backup:** in the settings, under "Backup", everything in Merks goes into one file and comes back from it: all entries and the settings, e.g. for a new phone or before trying another version of the app. The AI key is left out. Restoring replaces what is in Merks and says so first; links to the phone's calendar come back only where that appointment is still there.

### Changed

- **The app is now called "Merks"**, without the apostrophe: easier to find on the phone and in the stores, where searching for "merks" did not always find "Merk's". Nothing else changes; entries and settings stay.
- **Made for Android 16** (target API 36), as Google Play asks of new apps.

### Behind the scenes

- **A version for Google Play:** each release now also carries `merks-play.aab`, the bundle for Google Play. It is signed with the same key, so it installs over the APK from GitHub and the entries stay. Play brings its updates, so that version neither looks for nor installs any. For phones, `merks.apk` stays the file to download.

## 0.12.0

### What's new

- **Colours:** in the settings, under "Colour", the app and its widgets can be teal, red, pink, purple, blue or green. The background takes on a hint of the colour too.
- **Mixed colours:** "Mixed colours" uses all colours or the ones ticked: each day gets its own colour on the date tiles, in the list and in the widgets alike, and the buttons each another one.
- **Widgets follow the app's design:** light, dark or OLED black as chosen in the settings, no longer only as the phone is set (Android 12 and newer).
- **"Read file" widget:** a button for the home screen that opens a picture, a PDF or a calendar file right away. The "All in one" widget has this button too, from three cells wide; "Photo" beside it now shows its symbol only.
- **The note in the widgets:** what goes with the next appointment, e.g. what to bring, is shown in "Up next" and "All in one" where "Up next" or a following entry would be.
- **New versions are found by themselves:** whenever the app is opened, it asks GitHub for a new version and says so above the list. Nothing is downloaded until "Update now" is tapped. This can be switched off in the settings.
- **Speaking without a time limit:** under "Pauses while speaking" there is "Until I tap Done speaking": the recording then only ends with the button, however long the pauses.

### Changed

- **Speaking:** a pause no longer changes anything on the screen. "Still listening ... More to add?" is gone; the screen keeps saying "Listening" until it is over.
- **All-day appointments in the widgets:** they no longer hide what happens at a time on the same day. Two hours before an appointment, and while it lasts, the widgets show that one; afterwards the all-day one is back on top.
- **Headings in the list:** "Today", "Tomorrow", "This week", "Next week", "Later", "Notes" and "Ticked off" show where each part begins, so an appointment further away is seen to be further away.
- **The list** sorts a series by its next date once its time today is over, and a reminder that was put off by its new time.

### Fixed

- **Speaking:** words could vanish from the screen and come back, or be missing in the entry, when the phone's speech recognition started over after a short breath. What was said stays on the screen and in the entry.

## 0.11.2

### Changed

- **Weekly plans with marked appointments:** the check list shows only what is marked on the plan. A button below it, e.g. "Show 12 more dates", brings the others to tick as well.

### Fixed

- **Weekly plans with AI:** the AI often ticked every appointment, also when only some were marked with a highlighter. It is now asked about each entry on its own, and when it still ticks everything, the phone looks at the colours itself and ticks only what is marked. Reading such a plan takes a little longer for that.

## 0.11.1

### Fixed

- **Weekly plans with AI:** a plan with many appointments made the AI's answer longer than it was allowed to be. The answer was lost, and the phone read the plan itself instead. The answer may now be twice as long and is written more briefly; if it is cut off all the same, the appointments that are complete are kept.
- **Weekly plans without AI:** when the phone could not read some of the weekday headings, their columns were missing, so that for example only Thursday and Friday appeared. Two headings are now enough for the whole week, and the plan is read twice, so that a heading or a time lost in one reading comes from the other.
- A sentence under the plan ("Every first Thursday ...") no longer turns into an appointment.
- An appointment of which only the end time could be read is left out instead of being entered at the wrong time.

## 0.11.0

### What's new

- **Appointments from a picture, a file or a message:** in WhatsApp, a mail or the gallery tap "Share" and pick Merk's. A picture is read like a photo, a PDF with its first three pages together, a message is searched for dates; a short one like "tomorrow at 10 dentist" is understood like something said.
- **"From a picture or file"** on the main screen opens a picture, a PDF or a calendar file from the phone.
- **Calendar files (.ics)** from booking pages and invitations are taken over exactly: title, place, start and end, a series as a series. Merk's can also open them from a mail.
- **Weekly plans:** a plan of courses, groups or treatments with a column for each weekday becomes all its appointments, each with its own title and with the room or a remark in its note. What is marked on the plan with a highlighter is ticked; the rest can be ticked as well.

### Changed

- **Without AI,** the phone now reads a weekly plan column by column, so each time goes with its own title and day; misread titles are evened out with the way the plan writes them elsewhere.
- **With AI,** a plan comes with all its appointments (up to 40, before only 12), and none of them ends up in the note any more.

### Good to know

- Merk's reads a copy and deletes it afterwards; the original stays where it is. Entries say that they were taken from a file or message.
- With an AI key, pictures and messages go to the AI as photos do. Calendar files are read on the phone only.

## 0.10.0

### What's new

- **"All in one" widget:** what comes next and the buttons to speak and to photograph, on one card. Two rows high it shows the date tile, the title and when, the entry after it, and the long buttons "Speak" and "Photo"; one row high, round buttons sit beside it. "Put on the home screen" offers it first.
- **All widgets in a new look:** a calm card in the phone's light or dark mode, big round buttons, and in "Up next" the date tile from the list: teal for appointments, amber for reminders.
- **Clear print:** widgets cannot use the app's own font, so on most phones their text came out thin and plain. They now use the phone's font, bold where it matters.

### Changed

- Every widget fits its size and larger print without cutting anything off: a narrow "Up next" puts the day on top and lists the entries after it with their day above the title; a very low one puts everything in one line, the time first.
- "Up next" starts three cells wide, with room for the date tile.

### Good to know

- Widgets already on the home screen take on the new look by themselves after the update.

## 0.9.1

### What's new

- **Merk's as the calendar:** a new switch in the settings, for anyone who uses Merk's instead of the phone's calendar. Appointments then stay in Merk's only, and Merk's reminds you of them. The appointments already in the phone's calendar can be taken out of it right away, so the calendar app does not remind you as well; switched off again, they can go back in.
- **Choose when appointments remind you:** a week, a day or two hours ahead, the evening before at 6 pm, an hour, 30 or 15 minutes ahead, when it starts, or several of these (Settings → Remind me of appointments). Out of the box it stays the evening before and an hour ahead; all-day appointments remind at 8 in the morning.

### Changed

- The reminder for an appointment has "OK" instead of "Done": it puts away only this notification, so a tap a day ahead no longer cancels the reminder an hour ahead, and the appointment stays under "Up next" until it is over.
- Saving, alarms and widget updates are quicker and steadier: all parts of the app now share one connection to the entries, instead of opening a new one each time that stayed open until Android cleaned up.

### Good to know

- 0.9.0 was published without the app file: its build stopped at a test that gave the build server too little time. Everything from it is in 0.9.1.

## 0.9.0

Published without the app file; its changes came with 0.9.1.

## 0.8.0

### What's new

- **Appointments from a photo:** tap "Snap an appointment" in the app, or the new "Photo" widget, and photograph a letter or an appointment card. Merk's reads the date, the time and what it is about, and shows it to check and change before it goes into the calendar, with a note such as what to bring. A card with several treatments gives several appointments to tick; if no date was found, you can pick it yourself. The letter's own date, birthdays and dates that are over are left out.
- **With and without AI:** without an AI key, the phone reads the photo itself; that works well for printed text. With an AI key, the AI reads it, handwriting included. Without internet, the phone takes over.
- **The photo is not kept:** it is deleted as soon as it has been read. Only the line the date came from stays with the entry ("Read from a photo: …").
- "Put on the home screen" now offers the "Photo" button as well.

### Good to know

- The app is bigger now, about 14 MB instead of 5 MB: the reading on the phone needs its recognition data for German and English.

## 0.7.1

### What's new

- **Only what is current:** appointments and reminders whose time is over now leave the list by themselves, done or not, so what is still to come is always at the top. An appointment counts as over when it ends (an hour after it starts if no end was said), an all-day one at midnight, a reminder an hour after it rang. Appointments stay in the phone's calendar; notes and series stay in the app.

### Fixed

- The buttons of a reminder notification whose entry is gone now close the notification instead of doing nothing.

## 0.7.0

### What's new

- **Notes that go with an appointment:** say what belongs to it, for example what to bring or to buy for it. Tap "Add note" on the confirmation right after saving, or tap the entry and choose "Add a note by voice". The note shows below the appointment in the list, in the calendar entry, in the reminder and when sharing. A note spoken on its own can join an appointment afterwards with "Add to an appointment", and "Edit by typing" has a field for it.
- **The weekday at a glance:** the date in front of each entry now shows the weekday too, such as "Sat 14 Nov".
- **Choose how long to think:** under Settings → Pauses while speaking, the wait after a pause is short (1.5 s), normal (3 s) or long (6 s).

### Fixed

- **Speaking stopped too soon on some phones.** When the phone's speech recognition refused to start listening again right after a pause, or gave up early, Merk's saved at once. It now starts a fresh recognizer each time, tries again until the pause is really over, and ignores late messages of the one before.
- **Words could get lost:** when speech recognition ended without a final result, the words already shown on screen were thrown away. They now count. Tapping "Done speaking" saves what was understood even if the recognizer does not answer any more.
- **"Error 5":** this hiccup of the speech recognition is now tried again once by itself, and otherwise explained in plain words instead of a number.

## 0.6.3

### What's new

- **Time to think while speaking:** a short pause no longer ends the recording. Many phones stop listening after half a second of silence; Merk's now keeps listening, shows "Still listening …" with what you said so far, and puts it all together. Only after about three seconds without a word is it saved. Tap "Done speaking" to save right away.

## 0.6.2

### What's new

- **The date at a glance:** in the list, appointments and reminders now show the day and month, such as "18 Nov", in place of the calendar or bell symbol. You find a date without reading the lines.
- **"Up next" as a second big button:** the "Up next" widget now fits two cells wide, next to the "Speak" button, with the day on top and the time below the title. A tap opens the list with all entries, so it is a large, easy-to-hit way into the app. New ones start at that size; wider or taller shows more.
- **Edit by typing:** tap an entry and choose "Edit by typing" to correct its text, for example a name the speech recognition got wrong, or to pick another day and time. The calendar entry and the reminders follow. Changing by voice works as before.
- **Share:** the new share button at the top of the list passes on everything that is coming up as plain text, for example by WhatsApp or mail. To pass on a single entry, tap it and choose "Share".
- **Update in the app:** when "Check for updates now" finds a new version, "Update now" downloads it right in the app and opens the phone's installer. No more looking for the file on a web page. The first time, the phone asks you to allow Merk's to install its update; the app explains that step. If the download fails, the button offers the browser instead.
- **Both widgets from the app:** "Put on the home screen" now offers the "Speak" button and "Up next". In the phone's widget list, the button is now called "Speak".

### Fixed

- With large print set on the phone, the "Up next" widget could cut off its last line. It now shows only as much as fits.

## 0.6.1

### Better understanding without AI

Most people use Merk's without an AI key, so the built-in rules now understand a lot more, in English and German:

- **Time spans:** "Tomorrow from 10 to 12 handyman", "Friday from 2 to 4 pm", "between 2 and 4". The calendar event gets the right end, and the app shows it too.
- **Several days:** "Monday to Friday vacation" or "December 20 to 23 grandma visits" become one calendar event over all those days.
- **In the evening:** "today at 8" said in the evening now means 8 pm instead of a time that is already over. A bare "at 8" or "at 9" once the morning is past also means tonight; "at 10" or "at 11" still means tomorrow morning.
- **Short times are reminders:** "in 20 minutes", "in 2 hours", "in half an hour" now remind you on time instead of making a calendar appointment.
- **More series:** "every other Wednesday", "every second Wednesday", and "every weekday" or "on weekdays", a new series from Monday to Friday.
- **More dates:** "on the 15th", "Friday the 20th", "the 1st of next month", "a week from Friday", "Wednesday next week", "this weekend", "the first Monday of the month", "at midnight", "this afternoon", and "12/3" (month first in the US, day first elsewhere).
- **Cleaner titles:** "next week", "of every month", "until" and the like no longer end up in the title.
- "At 3:15" without am or pm is now in the afternoon.

In German, for example: "morgen von 10 bis 12 Uhr Handwerker", "vom 20. bis 23. Dezember Urlaub", "heute um 8", "in 2 Stunden", "jeden zweiten Mittwoch", "werktags um 7", "am 15.", "nächste Woche Mittwoch", "bis Freitag".

### Fixed

- Entries the AI recognised as lasting several days went into the calendar as a single day.

## 0.6.0

### What's new

- **Change by voice:** forgot the date or said the wrong time? Tap "Change" on the confirmation, or tap the entry in the list and then "Change date or time", and say only the new date or time, e.g. "Friday at 10". The title stays, the calendar entry and the reminders move along, and "Undo" brings the old time back. A note that gets a date becomes an appointment.
- **Up next at a glance:** a new widget "Up next" shows the next appointment or reminder on the home screen; made taller, it also lists the two after it.
- **On the lock screen:** under Settings → "Always show what's next", a quiet notification shows what comes next, also on the lock screen.

### Changed

- **Updates:** the app no longer looks for updates by itself. Under Settings there is now a button "Check for updates now"; it says whether a newer version is out and offers the download. The switch and the notice on the main screen are gone.

## 0.5.3

### Fixed

- With OLED mode on and a theme different from the phone's, the recording restarted itself over and over and never listened.
- When no sound reaches the app at all, it now says "I didn't hear anything" and why, as far as the phone tells: a running call, a muted microphone or another app using it. Before, it said "I didn't catch that", as if you had only mumbled.
- If the speech recognition is still busy, the app tries once more by itself.
- "Put button on home screen": some phones, Xiaomi above all, take the request and then do nothing. The app now notices that and explains how to add the widget, with a shortcut to the app settings on Xiaomi.
- The speech recognition now gets a plain language code and, if it refuses the language, tries again in its own default.

## 0.5.2

### Changed

- Releases are now checked to carry the real signing key, so every update installs over the app you have.
- The APK no longer contains an encrypted block of dependency data meant for Google.

## 0.5.1

### What's new

- **Theme:** choose light, dark or like the phone in the settings.
- **OLED mode** now makes the dark theme pure black; it no longer switches the app to dark by itself. If you had it on, the app stays dark.

## 0.5.0

### What's new

- **English:** the app now speaks English as well. It follows the phone (German phones get German, all others English), and the language can be chosen in the settings; on Android 13 and newer also in the system's app language settings.
- **Offline rules in English:** "Tomorrow at 10 dentist", "Remind me in 20 minutes to take the laundry out", "Every Monday take out the trash" and more work without AI.
- **Speech recognition** listens in the app's language; dates and times follow it too ("Fri, Nov 13, 10:00 AM").
- AI error messages appear in the app's language.

## 0.4.1

### What's new

- **OLED mode:** a switch in the settings for a pure black background, which saves power on OLED screens. The app then stays dark.
- **Widget:** the microphone now stands on its own, without the light circle, in all sizes.

## 0.4.0

A new look.

### What's new

- **New icon:** a speech bubble with an "m" and an amber dot, instead of a microphone like any dictation app.
- **Fresh design:** calm teal and warm amber on cream, the friendly Nunito font, rounded buttons and cards with a symbol for each kind of entry.
- **Dark mode:** the app follows the phone's light or dark setting.
- **Listening you can see:** the ring around the microphone grows with your voice.
- **Clearer settings:** a title bar with a back arrow, settings grouped, and each row can be tapped as a whole.
- **Widget and notifications** in the new style.

### Fixed

- Settings: tapping next to the key or model field ends the input and starts the check more reliably.

## 0.3.1

Includes 0.3.0, which was not released on its own.

### What's new

- **Series:** "jeden Montag", "jeden Tag um 8 Uhr", "alle zwei Wochen freitags", "jeden Monat am 1." or "jedes Jahr am 3. Dezember" become repeating calendar events.
- **Reminder the evening before:** appointments also notify at 18:00 on the day before. Can be switched off in the settings.
- **Buttons in reminders:** "Erledigt", "In 15 Min." and "In 1 Std." right in the notification. "Erledigt" on a series only settles that date.
- **Choose the AI model:** any Anthropic model can be entered; Haiku 5.5 is the default. Spellings like "Sonnet 5.5" are turned into the model ID.
- **Checks as you go:** key and model are checked as soon as you leave the field. An unknown model goes back to Haiku 5.5 with a short note, and the settings show whether the last AI request worked.

### Fixed

- The AI test failed with "No value for text" for models that think before they answer, such as Sonnet 5.5 and Opus 5.5.
- A model entered in the settings was lost when leaving without pressing "Speichern". Everything is now saved automatically.
- AI errors are shown as short German texts instead of raw HTTP codes.

## 0.2.1

Includes 0.2.0, which was not released on its own.

### What's new

- **Update notice:** the app checks GitHub once a day and tells you when a newer version is available. Can be switched off in the settings.
- **Resizable widget:** 2x2 by default, down to 1x1. Small sizes show only the microphone, flat wide sizes show icon and label side by side.
- **Compact recording:** only a small info appears at the bottom of the screen while listening. Afterwards a notification shows what was saved, with an undo action. Can be switched to full screen in the settings.

### Fixed

- The widget label was missing at 2x2.

## 0.1.0

First test version.

- **Widget:** one tap on the home screen, then speak.
- **Sorting:** what you say becomes an appointment, a reminder or a note. Appointments go into the phone calendar.
- **Reminders:** on time for reminders, one hour ahead for appointments, at 8:00 for all-day entries.
- **Offline first:** German date and time phrases are understood without internet. AI sorting with an Anthropic API key is optional.
