# Decisions

These are the choices I made while building ReOrgz. **The owner reviewed each
one before it went into `main`.**

They approved 1 to 39, some with changes, and then approved
[40 to 50](#new-decisions-from-your-changes), which came from those changes.
[51 to 55](#releases-and-updates) cover releases and updates, and they approved those too.
They later approved [56](#56-a-merge-doesnt-repeat-checks), which makes releases faster.

They then approved 58 to 70, which came from their first days with the app. They're under
[Changes after your first days with the app](#changes-after-your-first-days-with-the-app).

They approved 71 to 75 for version 1.2.0. Those are at the end of that section.

They then approved 76, which comes last in that section.

They approved [77 to 88](#changes-after-130) for version 1.4.0, and changed 78 and 84.

They approved [92 to 105](#the-move-to-rust), and changed 97.

They approved 116 to 128, about calendar links and email, and changed 124.

They approved [154 to 156](#the-cleanup-of-the-code), about less code of our own.

They approved 164 to 194, about cards, email as it comes in, contacts and the desktop app.

## The ones that affect you most

### 1. Every note change by Thoughty needs a card

- **Choice:** Thoughty can read, search, ask and send reminders freely. It can't change a notebook without your approval. Suggestions from one request share a card. You clear the ones you don't want and approve the rest with one press. One undo takes back the whole batch.
- **Why:** You asked for fewer presses and cards that are easy to read.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 2. Limits on Thoughty

- **Choice:** You can set every limit in the app. At first, Thoughty sends at most 5 reminders a day and none from 22:00 to 8:00. It takes 16 steps for each request. Decisions 90 and 91 cover how much text it gets.
- **Why:** You asked to set all of the limits yourself.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 3. Reviews are off until you turn them on

- **Choice:** Reviews are off until you turn them on. The setup pages show them, along with the folder, alarms, sync and the model.
- **Why:** You asked for setup pages.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 4. Voice notes go to the inbox first

- **Choice:** ReOrgz saves your words, then Thoughty suggests notes. The first copy stays in your inbox until you delete it.
- **Why:** You lose nothing if the model fails.
- **Other option:** Saving only what Thoughty suggests.
- **To change it later:** Easy
- **Status:** Replaced by decision 58

### 5. Only a note's own `:alarm:` tag rings

- **Choice:** A note doesn't ring because its parent has the tag.
- **Why:** One tag on a heading could set off many alarms.
- **Other option:** Passing the tag down, as org does with other tags.
- **To change it later:** Easy
- **Status:** Approved

### 6. An alarm rings for the next date even if the last one isn't done

- **Choice:** A repeating alarm keeps ringing on each new date.
- **Why:** A wake-up alarm must ring tomorrow even if you forget to mark today done.
- **Other option:** Waiting until you finish the task.
- **To change it later:** Medium
- **Status:** Approved

### 7. The way out of a code or item alarm

- **Choice:** You can match a slider, tap 25 numbers in order, or write a reason. The slider starts at 10 matches, and the reason at 150 words. You choose which ones ReOrgz offers. Each one can also be the normal way to stop an alarm.
- **Why:** You asked for the choices that QRAlarm has, and for the numbers task.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 8. Alarm volume and sound

- **Choice:** The alarm rings at your phone's alarm volume from the start. When you scan, the sound drops low for 30 seconds, once for each ring.
- **Why:** You asked for this.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 9. Late alarms

- **Choice:** If the phone was off and an alarm is more than 60 minutes late, you get a "Missed alarm" notification. It doesn't ring.
- **Why:** An old alarm at a random time is no help.
- **Other option:** Always ringing.
- **To change it later:** Easy
- **Status:** Approved

### 10. Sync stops before it deletes many files

- **Choice:** If sync wants to delete at least 3 files and at least half of them, it waits for your approval.
- **Why:** An empty server or folder is usually a mistake.
- **Other option:** Always following the server.
- **To change it later:** Easy
- **Status:** Approved

### 11. When sync tells you about problems

- **Choice:** The wait between tries grows from 30 seconds to 6 hours. You hear about a sign-in or setup problem at once, and about other problems after 1 hour. Being offline doesn't count as a failure.
- **Why:** You asked to hear about problems sooner.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 12. ReOrgz uses only one folder

- **Choice:** You pick one folder in Android's folder picker. ReOrgz can't see anything else.
- **Why:** You asked for access to only one folder.
- **To change it later:** Hard
- **Status:** Changed as you asked

### 13. Colors

- **Choice:** The app follows your phone's colors and its light or dark setting. Dark mode is pure black. If you turn off the phone's colors, you get black and green.
- **Why:** It matches your home screen.
- **Other option:** Always black and green.
- **To change it later:** Easy
- **Status:** Approved

## Org files

### 14. A new org library

- **Choice:** ReOrgz has its own parser. It keeps each byte that you don't change.
- **Why:** Orgzly's library changes spacing when it saves.
- **Other option:** Orgzly's `org-java`.
- **To change it later:** Hard
- **Status:** Approved

### 15. Your files are the only copy

- **Choice:** ReOrgz keeps notes in memory and has no database. An alarm isn't linked to a note. The note itself holds the date and the alarm tag. Links to notes and files now open when you tap them.
- **Why:** You asked how links work, and I found that links to notes didn't open.
- **To change it later:** Medium
- **Status:** Changed as you asked

### 16. Dates move as in Emacs

- **Choice:** One month after January 31 is March 3.
- **Why:** The same file gives the same result in both apps.
- **Other option:** The last day of the month.
- **To change it later:** Easy
- **Status:** Approved

### 17. New repeats use `++`

- **Choice:** New repeats use `++`, which skips the dates you missed. You can pick another kind. The app explains each kind and shows its next date.
- **Why:** You asked for clear descriptions of all three kinds.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 18. The end of a repeat

- **Choice:** The `REPEAT_UNTIL` property holds the last date. ReOrgz marks the task done after the last one. A date already in the file always counts, even if it's after the end.
- **Why:** Org has no end date, and a property doesn't break other apps.
- **Other option:** A special date format.
- **To change it later:** Medium
- **Status:** Approved

### 19. Emacs doesn't know about the end date

- **Choice:** If you finish a task in Emacs, it keeps repeating until you finish it in ReOrgz.
- **Why:** Only a change to your Emacs setup could fix this.
- **Other option:** Giving you an Emacs script. I can write one if you want it.
- **To change it later:** Easy
- **Status:** Approved

### 20. Done tasks get a closed date

- **Choice:** ReOrgz adds `CLOSED`. For repeats, it sets `LAST_REPEAT` and adds a line to `LOGBOOK`.
- **Why:** Emacs does the same with common settings.
- **Other option:** No record.
- **To change it later:** Easy
- **Status:** Approved

### 21. An extra property, `ALARM_DAYS`

- **Choice:** It limits an alarm to some weekdays. The plan didn't have it.
- **Why:** "Weekdays only" is a common need, and org can't repeat that way.
- **Other option:** Five separate alarms.
- **To change it later:** Easy
- **Status:** Approved

### 22. Day names in dates are in English

- **Choice:** `<2026-12-24 Thu>` stays the same in any phone language.
- **Why:** Emacs and other apps expect it.
- **Other option:** Your phone's language.
- **To change it later:** Easy
- **Status:** Approved

### 23. Old text encodings stay until you convert them

- **Choice:** A file that isn't UTF-8 stays as it is. You can convert it from the notebook's menu. You see a preview first, and you can undo it.
- **Why:** You asked for a way to convert.
- **To change it later:** Easy
- **Status:** Changed as you asked

### 24. Undo goes back 50 steps

- **Choice:** Undo merges, so it keeps newer changes from sync. It resets when the app closes.
- **Why:** It's enough for mistakes.
- **Other option:** Saving undo steps in a file.
- **To change it later:** Easy
- **Status:** Approved

## Sync

### 25. One folder, several ways to sync

- **Choice:** You can use Syncthing, WebDAV and Git together, for the same folder.
- **Why:** It's simple, and the merge rules are the same for all.
- **Other option:** A sync setting for each notebook, as in Orgzly.
- **To change it later:** Hard
- **Status:** Approved

### 26. Merges go note by note

- **Choice:** ReOrgz asks you only when both sides change the same part of the same note. For a closed date, it keeps the later one.
- **Why:** Most changes don't really clash.
- **Other option:** Merging line by line.
- **To change it later:** Hard
- **Status:** Approved

### 27. Syncthing conflict files

- **Choice:** ReOrgz merges each conflict file and then deletes it. If it can't tell which side deleted something, it keeps both.
- **Why:** Syncthing doesn't keep the version that both started from.
- **Other option:** Leaving the files for you.
- **To change it later:** Medium
- **Status:** Approved

### 28. Where Git keeps its data

- **Choice:** In the app's private storage, not in your notebooks folder. See decision 40.
- **Why:** Syncthing must not copy a Git folder. It causes damage.
- **Other option:** A `.git` folder next to your notes.
- **To change it later:** Medium
- **Status:** Approved

### 29. Other files in Git

- **Choice:** If a file that isn't org changes on both sides, ReOrgz keeps both. The server's copy gets "(from server)" in its name.
- **Why:** It can't merge pictures.
- **Other option:** Asking you.
- **To change it later:** Easy
- **Status:** Approved

### 30. The first SSH connection

- **Choice:** ReOrgz trusts a server the first time and remembers it. If its identity changes, sync stops and tells you.
- **Why:** Most SSH apps work this way.
- **Other option:** Showing you the fingerprint first.
- **To change it later:** Easy
- **Status:** Approved

### 31. Home servers

- **Choice:** ReOrgz allows addresses with no encryption (`http://`) and certificates that you add to the phone.
- **Why:** Home servers and local models often need them. Use them only on a network you trust.
- **Other option:** Only secure addresses.
- **To change it later:** Easy
- **Status:** Approved

### 32. Syncthing's certificate

- **Choice:** ReOrgz accepts Syncthing's own certificate only when Syncthing runs on this phone.
- **Why:** Syncthing makes its own certificate, which Android doesn't trust. The connection never leaves the phone.
- **Other option:** Asking you to install the certificate.
- **To change it later:** Easy
- **Status:** Replaced by decision 202

### 33. No copies of passwords or settings in Google backups

- **Choice:** Passwords and keys are encrypted on the phone and stay there.
- **Why:** A backup could leak them. You set up sync again on a new phone.
- **Other option:** Android's backup.
- **To change it later:** Easy
- **Status:** Approved

## How it's built

### 34. Android 12 to 16

- **Choice:** The app needs Android 12 and is made for Android 16.
- **Why:** You chose Android 12 or later.
- **Other option:** Newer rules, which would add work with no gain.
- **To change it later:** Easy
- **Status:** Approved

### 35. Fewer libraries

- **Choice:** The app has no Room, Hilt or media3. It uses Android's own player.
- **Why:** The code is shorter and builds faster.
- **Other option:** The same set as QRAlarm.
- **To change it later:** Medium
- **Status:** Approved

### 36. Alarms work before the first unlock

- **Choice:** The phone keeps the next 3 rings for each alarm in storage that opens before you unlock it. It holds the titles of those notes.
- **Why:** An alarm must ring after an overnight restart.
- **Other option:** Ringing only after you unlock.
- **To change it later:** Medium
- **Status:** Approved

### 37. The app file is about 107 MB

- **Choice:** Most of it is code to recognize objects and labels, sounds, and libraries that I didn't shrink.
- **Why:** Shrinking can break Git and the camera code in ways that only a phone shows.
- **Other option:** Shrinking the code later.
- **To change it later:** Easy
- **Status:** Approved

### 38. The app's own signing key

- **Choice:** I made a key and sent it only to you. It isn't in Git.
- **Why:** Updates install over the old app only with the same key.
- **Other option:** A key in GitHub's secrets. You can add it later.
- **To change it later:** Easy
- **Status:** Approved. `docs/RELEASES.md` explains how to change the key later.

### 39. Not included

- **Choice:** Clock tables, habit graphs, running code, LaTeX, Dropbox and your phone's calendar. ReOrgz keeps org text that uses them.
- **Why:** The plan left them out.
- **Other option:** Adding them later.
- **To change it later:** Easy
- **Status:** Approved

## New decisions from your changes

Your changes to the first 39 led to these choices.

### 40. Git works on a private copy of your notes

- **Choice:** ReOrgz copies changes between your folder and Git's copy at each sync. Hidden files, such as `.gitignore`, stay only in Git's copy. Git also waits for your approval before it deletes many files.
- **Why:** Git can't work inside a folder from Android's picker. A copy uses more space.
- **Other option:** Leaving Git out.
- **To change it later:** Hard
- **Status:** Approved

### 41. A different folder starts sync from the beginning

- **Choice:** If you pick another folder, ReOrgz forgets what it synced before. The next sync joins both sides and deletes nothing.
- **Why:** Otherwise, notes that aren't in the new folder would look deleted.
- **Other option:** Asking you each time.
- **To change it later:** Medium
- **Status:** Approved

### 42. A safety copy before each save

- **Choice:** ReOrgz keeps the old and new text until a save is complete. If a save stops halfway, it repairs the file the next time it reads the folder.
- **Why:** Android can't replace a file from the picker in one step.
- **Other option:** No copy, with a small risk of a damaged note.
- **To change it later:** Easy
- **Status:** Approved

### 43. When the ways out apply

- **Choice:** They stop only alarms that need the camera. If you turn all three off, ReOrgz still offers all three. A written reason may be 50 words over your minimum.
- **Why:** An alarm must always have a way to stop it.
- **Other option:** Allowing an alarm with no way out.
- **To change it later:** Easy
- **Status:** Approved

### 44. Scanning also stops the shaking

- **Choice:** The phone doesn't vibrate during the 30 seconds of low sound.
- **Why:** It's hard to scan with a phone that shakes.
- **Other option:** Keeping the vibration on.
- **To change it later:** Easy
- **Status:** Approved

### 45. A warning about low alarm volume

- **Choice:** Settings and setup warn you if your alarm volume is under a quarter. ReOrgz doesn't change it.
- **Why:** ReOrgz no longer raises the volume, so you could miss an alarm.
- **Other option:** No warning.
- **To change it later:** Easy
- **Status:** Approved

### 46. Changes that you clear count as rejected

- **Choice:** When you approve a batch, Thoughty hears which changes you cleared, but not why. Press "Reject" to give a reason.
- **Why:** The card closes in one press.
- **Other option:** Keeping those changes open.
- **To change it later:** Easy
- **Status:** Approved

### 47. The range of Thoughty's limits

- **Choice:** You can set 4 to 50 steps. Decision 91 has the limits in tokens, which replace the one in characters.
- **Why:** Lower values break most requests. Higher ones are more than most models accept.
- **Other option:** Any number.
- **To change it later:** Easy
- **Status:** Approved

### 48. Where links go

- **Choice:** A link to a note opens the first note that matches. A link to another file, such as a picture, opens it in another app.
- **Why:** Org has no rule for two notes with the same title. Links with an ID are exact.
- **Other option:** Asking you which note you mean.
- **To change it later:** Easy
- **Status:** Approved

### 49. You choose the old encoding

- **Choice:** To convert a notebook, you pick the language of its text from 8 choices.
- **Why:** ReOrgz can't detect old encodings with certainty.
- **Other option:** A guess that may be wrong.
- **To change it later:** Easy
- **Status:** Approved

### 50. Setup needs a folder

- **Choice:** You can skip every setup step except the folder.
- **Why:** ReOrgz can't show or save notes without one.
- **Other option:** A private folder in the app.
- **To change it later:** Easy
- **Status:** Approved

## Releases and updates

You asked for releases through semantic-release and for update checks in the app.

### 51. The first release is 1.0.0

- **Choice:** semantic-release always starts there. Later versions follow the commit messages.
- **Why:** It's the tool's rule.
- **Other option:** Marking today's version as 0.2.0 first, so that the next one is 0.3.0.
- **To change it later:** Hard after the first release
- **Status:** Approved

### 52. Every merge into `main` can make a release

- **Choice:** GitHub first runs every check, including the phone test. If the commits hold no feature or fix, there's no release.
- **Why:** You get each fix at once.
- **Other option:** Releasing only when you press a button.
- **To change it later:** Easy
- **Status:** Approved

### 53. GitHub holds your signing key

- **Choice:** `nix run .#setup-key` adds the key and its password as GitHub secrets. Only a push to `main` uses them.
- **Why:** GitHub can't sign the app without them.
- **Other option:** Signing each release on your computer.
- **To change it later:** Easy
- **Status:** Approved

### 54. The app asks before it updates

- **Choice:** ReOrgz checks GitHub once a day and tells you once about each new version. It downloads and installs only when you press the button, and Android asks you to confirm.
- **Why:** An update should never surprise you. You can turn off the daily check.
- **Other option:** Installing new versions without asking.
- **To change it later:** Easy
- **Status:** Approved

### 55. ReOrgz can ask Android to install apps

- **Choice:** The app needs this permission to install its own updates. It accepts a download only if it matches GitHub's checksum, and Android accepts it only with your key.
- **Why:** Without the permission, you would download and open each file yourself.
- **Other option:** A link to the releases page.
- **To change it later:** Easy
- **Status:** Approved

### 56. A merge doesn't repeat checks

- **Choice:** After a merge, GitHub compares the files on `main` with those that already passed every check. If they're identical, it releases at once. If anything differs, it runs every check first.
- **Why:** A release takes about 2 minutes instead of 18, and the same tests on the same files show nothing new.
- **Other option:** Running every check again before each release.
- **To change it later:** Easy
- **Status:** Approved

### 57. Slow alarm tests run once a week

- **Choice:** Each push runs the quick tests. The alarm and restart tests on an emulator, and Android's code check, run each Monday or when you start them.
- **Why:** You asked for a much faster suite. Waiting for real alarms took most of the time.
- **Other option:** Running everything before each release. That would catch an alarm fault before you get it.
- **To change it later:** Easy
- **Status:** Approved

## Changes after your first days with the app

### 58. Your spoken words go to Thoughty only

- **Choice:** The widget's voice button opens a new chat with the keyboard ready, and you use your phone's voice typing. ReOrgz makes no copy in the inbox. The menu of each message you sent has "Save to inbox". If you add your own speech service, the chat also shows a microphone button. Without a model, the voice button opens a normal new note.
- **Why:** You asked for this. It replaces decision 4.
- **Other option:** Keeping a copy in the inbox each time.
- **To change it later:** Easy
- **Status:** Approved

### 59. Some colors never follow your phone

- **Choice:** To do and late are red, other open states are blue, and done is green. Thoughty is violet, or teal if your phone is violet. New and changed notes are yellow. Your phone's colors stay on everything else. The teal on light screens is a bit darker than in the picture you approved, because the first one was hard to read on gray.
- **Why:** You asked for colors that stand out and keep their meaning. This adds to decision 13.
- **Other option:** All colors from the phone.
- **To change it later:** Easy
- **Status:** Approved

### 60. A task under "Coming up" also shows on its own day

- **Choice:** The top group lists it with the days left. If its day is within the days your agenda shows, it's there too. Tasks that repeat every week or more often stay out of the group.
- **Why:** Each later day stays complete, and daily tasks don't fill the top.
- **Other option:** Showing it only at the top.
- **To change it later:** Easy
- **Status:** Replaced by decision 160

### 61. A late task that repeats stays under "Repeating"

- **Choice:** Only one-time tasks go into the red "Late" section. A late repeating task says how late it is in red words.
- **Why:** One missed daily task would otherwise fill that section each morning.
- **Other option:** Every late task in the red section.
- **To change it later:** Easy
- **Status:** Approved

### 62. Approving a card keeps your own changes

- **Choice:** If a note changed after Thoughty made its card, ReOrgz joins both changes. The card expires only if both changed the same part. A card that deletes a note expires after any change to it.
- **Why:** Cards often failed because one word was different.
- **Other option:** Expiring after any change.
- **To change it later:** Easy
- **Status:** Approved

### 63. Your next message cancels open cards and questions

- **Choice:** Each one becomes a line that says "Canceled", and Thoughty learns about it. A regular review doesn't cancel anything.
- **Why:** You asked for this. A question counts too, because your message is usually the answer.
- **Other option:** Leaving questions open.
- **To change it later:** Easy
- **Status:** Approved

### 64. Chats stay on the phone until you delete them

- **Choice:** There's no limit on how many. They don't sync, and backups leave them out. A card in an old chat waits until you open that chat again.
- **Why:** Chats can hold private notes.
- **Other option:** Deleting chats after some time, or saving them as org files.
- **To change it later:** Easy
- **Status:** Approved

### 65. "Reject" sends no reason unless you ask for it

- **Choice:** The button closes the card at once. "Reject and say why" is in the card's menu, and Thoughty then answers your reason.
- **Why:** Two buttons keep the card simple.
- **Other option:** Asking for a reason each time.
- **To change it later:** Easy
- **Status:** Approved

### 66. Thoughty can't drop an alarm by accident

- **Choice:** Thoughty sets reminders in fields of their own. If it changes a note's other tags, tags such as `:alarm:` stay. A wrong sound, code or item name comes back to it with the names that work.
- **Why:** Models often send a new list of tags and forget the old ones.
- **Other option:** Letting the new tags replace everything.
- **To change it later:** Easy
- **Status:** Approved

### 67. A notebook's color and icon go into its org file

- **Choice:** ReOrgz adds two lines, `#+REORGZ_COLOR` and `#+REORGZ_ICON`. Emacs ignores them.
- **Why:** Your other devices then show the same look.
- **Other option:** Saving them only on the phone.
- **To change it later:** Easy
- **Status:** Approved

### 68. What counts as new or changed

- **Choice:** A note gets the yellow mark when Thoughty, sync or another app adds or changes it. The mark goes away when you open the note or when Android closes the app. A notebook that is new gets no marks.
- **Why:** Your own changes need no mark, and a new notebook would light up completely.
- **Other option:** Keeping marks until you open each note.
- **To change it later:** Easy
- **Status:** Approved

### 69. While you drag in the calendar, the month covers the list

- **Choice:** Hold a task and the month appears on top. A shorter move than about 6 millimeters changes nothing.
- **Why:** The day you want may be far up the page. A small shake must not change a date.
- **Other option:** Dragging only while the month is on the screen.
- **To change it later:** Easy
- **Status:** Approved

### 70. Thoughty sees notes that match your message, and picks the notebook

- **Choice:** Each message you send brings up to 6 open notes with a similar title. Notebooks that you hide from Thoughty stay hidden. Thoughty picks the notebook for a new note instead of asking, and the card shows it.
- **Why:** Small models forget to search. They then add the same task twice or ask about things your notes already say.
- **Other option:** Letting the model search on its own.
- **To change it later:** Easy
- **Status:** Approved

### 71. Done tasks stay hidden until you ask for them

- **Choice:** The agenda and the calendar each have a "Show done" tick box, and it starts off. ReOrgz remembers each one. Agenda and calendar widgets have their own tick box in the widget's settings. The agenda starts today, so it shows only done tasks dated today or later.
- **Why:** You asked for this. The calendar used to show every done task, and I never listed that for you to review.
- **Other option:** One tick box for all of these places.
- **To change it later:** Easy
- **Status:** Approved

### 72. A swipe in a notebook acts at once, and you can undo it

- **Choice:** Swipe right to delete a note, or left to archive it. Notes inside it go too, and the message says how many. Nothing asks you to confirm. In an archive, a swipe left restores the note. You must swipe a third of the way across.
- **Why:** Email apps work this way, and Undo is quicker than a question each time.
- **Other option:** Asking before each delete.
- **To change it later:** Easy
- **Status:** Approved

### 73. The sweep leaves done tasks that hold open ones

- **Choice:** "Archive all done tasks" is at the top of each notebook. It moves every finished task to the archive file, including canceled tasks and done tasks inside open ones. If a done task still has an open task inside, it stays, and the message says how many stayed. One undo takes back the whole sweep.
- **Why:** An open task in the archive would leave the agenda, and its alarm would stop.
- **Other option:** Moving the open tasks too.
- **To change it later:** Easy
- **Status:** Approved

### 74. Large requests to Thoughty

- **Choice:** Thoughty now knows that one press approves a whole batch. Its instructions tell it to suggest everything at once and not to warn, ask first or split the work. It can archive, delete or move many notes in one call, and you still get one card for each. A new suggestion also no longer uses up one of the 16 steps in a request, for the first 100 suggestions.
- **Why:** You asked for the first part. The step limit was a second cause: a model that suggests one change at a time had to stop after about 15.
- **Other option:** A higher step limit in Thoughty's settings.
- **To change it later:** Easy
- **Status:** Approved

### 75. Reviews and reminders get their own chats

- **Choice:** The list of chats has two new sections, "Scheduled" and "Reviews". Each review runs in its own chat and doesn't touch the open one. Each reminder from Thoughty opens its own chat when it's due, and you can answer there. Reminders still to come are listed under "Scheduled", where you can cancel them. Each section shows the newest three, then a "Show more" button. The number on the Thoughty tab includes what waits in these chats.
- **Why:** You asked for this. Reviews used to land in whatever chat was open. Reviews from before this change stay where they are.
- **Other option:** One chat for all reviews and one for all reminders.
- **To change it later:** Easy
- **Status:** Approved

### 76. Thoughty can read your archives

- **Choice:** Thoughty knows which archives you have, and can read and search them. It looks there when you ask about the past, or when it finds nothing in your notebooks. If a normal search leaves out archived notes, Thoughty sees how many. If you hide a notebook from Thoughty, its archive stays hidden too.
- **Why:** You asked for this. Without your archives, Thoughty misses much of what happened before.
- **Other option:** Looking in archives only when your message names them.
- **To change it later:** Easy
- **Status:** Approved

## Changes after 1.3.0

These come from your notes on versions 1.2.0 and 1.3.0.

### 77. Alarms a few minutes from now

- **Choice:** Thoughty passes on "in 5 min", and ReOrgz works out the time from the moment you sent the message. It rounds up to a whole minute. If you approve after that time, the alarm rings at the next minute. An alarm that would never ring now gives Thoughty an error instead of a card.
- **Why:** You asked for this. Models are bad at reading the clock, and org files store no seconds.
- **Other option:** Counting from the moment you approve.
- **To change it later:** Easy
- **Status:** Approved

### 78. Thoughty can search the common objects

- **Choice:** Thoughty's instructions name a few objects as examples. A new tool, `find_alarm_stop`, searches all 80 of them and your saved codes and items. It understands other names, such as "mug" for cup, and places or kinds, such as "something in the kitchen". In the app, the choice is now called "Show a common object", under **Set alarm > How to stop the alarm**.
- **Why:** You couldn't find this, and neither could Thoughty. You asked for a tool instead of the whole list in each request, which also leaves more room for your chat.
- **Other option:** The whole list in Thoughty's instructions.
- **To change it later:** Easy
- **Status:** Approved, changed by you

### 79. Messages close after three seconds

- **Choice:** Every message at the bottom of the screen closes after three seconds, with or without an Undo button. A new message replaces the old one at once.
- **Why:** You asked for three seconds or less.
- **Other option:** Two seconds. That is short for reading the message and pressing Undo.
- **To change it later:** Easy
- **Status:** Approved

### 80. Hold a note to select it

- **Choice:** In a notebook, hold a note to select it, then tap others to add them. You can move, archive or delete them together. The up and down button changes the top bar into four arrows. Selected notes have a gray background, and the notes inside them a lighter one. The menu that used to open when you hold a note is now under the three dots, when one note is selected. In the agenda, holding a note still opens the menu.
- **Why:** You asked for this, as in Orgzly Revived. The rows are also closer together all the time, not only while you select.
- **Other option:** Keeping the old menu, with "Select" in it.
- **To change it later:** Medium
- **Status:** Approved

### 81. How the arrows move notes

- **Choice:** Up and down move the selected notes past the next note at the same level, along with the notes inside them. The right arrow puts them inside the note above. The left arrow puts them right after the heading they were in. A note that can't go further stays, and the others still move.
- **Why:** No text is lost, and no level is skipped.
- **Other option:** Letting up and down move a note into another heading.
- **To change it later:** Medium
- **Status:** Approved

### 82. Swipe colors

- **Choice:** Archive is yellow and delete is red. The color starts soft and becomes full when letting go would act. Restoring a note from an archive keeps your phone's color.
- **Why:** You asked for these colors.
- **Other option:** Full color from the start of the swipe.
- **To change it later:** Easy
- **Status:** Approved

### 83. The calendar slides

- **Choice:** The next month, week or day slides in and follows your finger. The arrows slide too. "Today" and the month list go straight to a date that is far away.
- **Why:** You asked for this for months. Weeks and days now work the same way.
- **Other option:** Sliding only between months.
- **To change it later:** Easy
- **Status:** Approved

### 84. Alarms have their own button in the bottom bar

- **Choice:** The bar holds Agenda, Calendar, Alarms, Notebooks and Thoughty. Their names keep one size, so all five fit even with large text. The Alarms screen shows the next alarm first, and at the end the alarms that won't ring, with the reason. Each alarm has a switch. Tap an alarm to change it or open its note, and press the add button for a new one.
- **Why:** You asked for this. Alarms stay in their own notebooks.
- **Other option:** A button at the top of the agenda.
- **To change it later:** Easy
- **Status:** Approved, changed by you

### 85. Turning an alarm off adds a property

- **Choice:** The switch writes `ALARM_OFF` to the note. The alarm keeps its time and settings, and syncs as off to your other devices. Setting the alarm again turns it on.
- **Why:** Removing the `alarm` tag would lose the difference between "off for now" and "not an alarm".
- **Other option:** Keeping the switch on the phone, so another phone would still ring.
- **To change it later:** Hard, because the property is in your files
- **Status:** Approved

### 86. Scheduled tasks for Thoughty

- **Choice:** You write a request and choose when it runs: once, or every few hours, days, weeks or months. You can also ask Thoughty to set one up, and it shows you a card to approve. Each run gets its own chat under "Scheduled" and sends a notification. It can suggest changes, but you still approve each one. Find the list in the panel of past chats or in Thoughty's settings.
- **Why:** You asked for this, like the scheduled tasks in Claude.
- **Other option:** Letting some tasks change notes without approval.
- **To change it later:** Medium
- **Status:** Approved

### 87. When a scheduled task runs

- **Choice:** A task needs an internet connection, unless the model runs on your phone. If your phone was off or offline, a missed task runs once when it can, not once for each time it missed. Android can delay a task by some minutes to save power. Tasks stay on the phone and don't sync.
- **Why:** Syncing them would make two phones do the same work twice.
- **Other option:** Skipping missed runs.
- **To change it later:** Easy
- **Status:** Approved

### 88. Short reminders ignore quiet hours

- **Choice:** If you ask Thoughty to remind you "in 20 minutes", the reminder comes then, even in quiet hours. Other reminders still wait until quiet hours end.
- **Why:** You chose that exact time a moment ago.
- **Other option:** Moving these to the end of quiet hours too.
- **To change it later:** Easy
- **Status:** Approved

### 89. The time comes with each message

- **Choice:** Each message you send brings the date and time with it. Before, they stood at the top of Thoughty's instructions.
- **Why:** You asked for this. A model server keeps its work on the start of a request, and must redo everything after the first change. The clock changed that start every minute, so a home model had to read the whole chat again.
- **Other option:** Only the date in the instructions, which would still change once a day.
- **To change it later:** Easy
- **Status:** Approved

### 90. A full chat loses its oldest half at once

- **Choice:** When a chat fills the model's context, Thoughty forgets the oldest turns until half of the space is free. It then forgets nothing until the chat is full again.
- **Why:** Before, a long chat lost its oldest message each time, so the server had to read the rest again on every turn.
- **Other option:** Forgetting as little as possible, which keeps more of the chat but makes every turn slow.
- **To change it later:** Easy
- **Status:** Approved

### 91. Limits in tokens, for the whole chat and for each turn

- **Choice:** There are two limits, and you type both. The overall limit is the model's context length, 32,768 tokens at first. ReOrgz keeps a quarter of it free for the answer, up to 8,192 tokens. The limit for each turn is 16,384 tokens at first, and covers your message and all that Thoughty reads and writes to answer it. At that limit, Thoughty stops, as it does after its last step. ReOrgz uses the server's own count of tokens to correct its estimate. The old limit in characters is gone, and its value doesn't carry over.
- **Why:** You asked for limits that fit how models work, and for one limit for each turn and one for the whole chat.
- **Other option:** Reading the context length from the server. Many servers don't give it, or give the most that the model supports instead of what you set.
- **To change it later:** Easy
- **Status:** Approved

## The move to Rust

You approved 92 to 98, and changed 97. They come from your plan to run Thoughty on your server.

### 92. One org library in Rust, for the server and the app

- **Choice:** `rust/orgzly` does all that `:liborgzly` does: it reads, edits, merges, searches and archives org files, and helps the editor. The app still uses the Kotlin copy. It moves to Rust later, and then the Kotlin copy goes.
- **Why:** You asked for this. The server and the app change the same files, so they must follow the same rules.
- **Other option:** Running the Kotlin library on the server, which needs Java there.
- **To change it later:** Easy until the app uses it, then hard
- **Status:** Approved

### 93. A comparison proves that both copies match

- **Choice:** One program makes random files, edits and merges, gives them to both copies, and compares each result. A fuzzer does the same and looks for cases that reach new code. GitHub compares 300,000 new cases on each push, and runs the fuzzer once a week.
- **Why:** You asked for fuzzing. Tests written by hand miss rare cases: random cases alone didn't find all of the differences that this found.
- **Other option:** Only translating the Kotlin tests to Rust.
- **To change it later:** Easy. It goes when the Kotlin copy goes.
- **Status:** Approved

### 94. An hourly repeat without a time stops at today

- **Choice:** A date such as `<2026-12-20 Sun ++1h>` has no time, so one hour can't move it. When you finish such a task, its date now becomes today. The agenda shows it on its own date, and today if it's late.
- **Why:** The app used to stop responding when it showed or finished such a task, because it looked for the next date forever. The comparison found both.
- **Other option:** Refusing to finish the task, as Emacs does.
- **To change it later:** Easy
- **Status:** Approved

### 95. Strange input never stops the Rust library

- **Choice:** If a repeat would pass the last year, the date stays as it is. A search reads at most 1,500 brackets inside each other and ignores the rest. The Kotlin library can stop with an error in both cases.
- **Why:** The server must keep running, whatever a file or a model sends it.
- **Other option:** Passing an error to every caller, for cases that no real note has.
- **To change it later:** Easy
- **Status:** Approved

### 96. Letters and spaces follow Java on a computer

- **Choice:** Rust counts spaces, line ends and capital letters as Java does on a computer. The comparison skips letters that are newer than Java's list.
- **Why:** A different idea of a space would change the bytes in your files. Android reads a few patterns in its own way: it can take digits from other scripts as a date, for example. The Rust library will read such text the same way on the phone and on the server.
- **Other option:** Rust's own rules, which differ for rare spaces and line ends.
- **To change it later:** Medium
- **Status:** Approved

### 97. All of `:core` moves to Rust too

- **Choice:** Every rule in `:core` gets a Rust copy in `rust/rules`, and the comparison covers each one. The agenda, alarm times, links and tags come first. Then come the ringing of alarms, sync, updates, colors, the camera's results and Thoughty. When all of it is there, the app uses the Rust code, and both Kotlin modules go.
- **Why:** You asked for this. The app and the server then share one set of rules, and Kotlin keeps only the screens and the parts that talk to Android.
- **Other option:** Keeping the rules that only the phone needs in Kotlin. That was my first choice, and you changed it.
- **To change it later:** Hard once the app uses it
- **Status:** Approved, with your change

### 98. A sweep never archives its own archive heading

- **Choice:** An archive setting can name a heading in the same file. ReOrgz now finds that heading even if it starts with a state, such as `#+ARCHIVE: ::* DONE tasks`, and leaves it in place.
- **Why:** "Archive done notes" never ended in such a file, because the new heading looked finished too. The fuzzer found this.
- **Other option:** Refusing such a heading.
- **To change it later:** Easy
- **Status:** Approved

### 99. The Rust code uses well-known libraries where it can

- **Choice:** Libraries read JSON (`serde_json`), count dates (`chrono`), compare versions (`semver`), measure how alike two words are (`strsim`) and find words and sentences (`icu_segmenter`). Code of our own stays only where a result must match org or the Kotlin copy exactly, such as the org parser, the merge and the way dates print.
- **Why:** You asked for this. Many people test these libraries, so we have less code to check.
- **What changes:** The Rust copy differs from Kotlin in five small ways. It refuses JSON that breaks the rules, and then Thoughty tells the model to try again. It writes some rare numbers in another form. It refuses a version such as "01.2.3". It can split words with hyphens and unusual marks in another place. Its last year is 262,142, and Kotlin's is 999,999,999.
- **Other option:** Writing each part by hand to match Kotlin fully.
- **To change it later:** Easy
- **Status:** Approved

### 100. Archiving says where the note went

- **Choice:** The archive step now gives the exact place of the note in the archive. Before, Thoughty searched the archive for its title.
- **Why:** The search failed if the notebook has task words of its own, such as `#+TODO: A | B`. The id that Thoughty keeps could then point to another note. The comparison found this. Both copies have the fix.
- **Other option:** A better search, which could still pick the wrong one of two equal notes.
- **To change it later:** Easy
- **Status:** Approved

### 101. UniFFI connects the app to Rust

- **Choice:** Mozilla's UniFFI writes the Kotlin code that calls Rust. It needs JNA, a well-known library that finds the Rust code on the phone. The build makes this code each time, so it isn't in the repository.
- **Why:** Mozilla uses UniFFI in Firefox for Android. Writing these calls by hand is where most crashes come from.
- **What changes:** The app grows from 108 to 115 MB, because it now holds the Rust code. In a notebook with 5,000 notes, the agenda takes 108 ms on a computer. The Kotlin code took about 150 ms.
- **Other option:** Writing the calls by hand, which gives a smaller app.
- **To change it later:** Medium
- **Status:** Approved

### 102. The build needs Rust and Android's C tools

- **Choice:** The flake now also holds Rust from `rust-overlay`, `cargo-ndk` and Android's NDK. Gradle runs Cargo by itself, so `nix run .#build` works as before.
- **Why:** The Rust compiler in Nix's own packages can't build for Android.
- **What changes:** The first build takes some minutes longer. The app that you install runs only on 64-bit ARM phones, as before. The test app also runs on the emulator.
- **Other option:** Building the Rust code by itself and keeping the result in the repository.
- **To change it later:** Easy
- **Status:** Approved

### 103. Rust reads what older versions saved

- **Choice:** Your settings, alarms, chats and sync state stay in the same files, in the same form. Rust now reads and writes the parts that it owns.
- **Why:** You update the app and nothing resets. The old Kotlin code wrote a set of these files, and a test checks that every value in them is still there after the update.
- **Other option:** A new form, with a step that changes the old files once. You then couldn't go back to an older version.
- **To change it later:** Medium
- **Status:** Approved

### 104. The tests moved to Rust, and the comparison is gone

- **Choice:** `:liborgzly` and `:core` are gone, and so are the comparison, its fuzzer and the search for tests that catch nothing. Their 109 Kotlin tests became 96 Rust tests, which use the `proptest` library. `nix run .#fuzz` now runs those on new random cases. GitHub does that once a week.
- **Why:** With no Kotlin copy, there is nothing to compare. The last comparison ran 60,000 cases and found no difference.
- **What changes:** The new limits are 40 tests for `rust/orgzly` and 65 for `rust/rules`. A release now also waits for the Rust tests.
- **Other option:** Keeping the Kotlin copy only for comparing. Each change would then need writing twice.
- **To change it later:** Easy. `cargo-mutants` can find tests that catch nothing, if you want that back.
- **Status:** Approved

### 105. Libraries come from Google's copy of Maven Central first

- **Choice:** Gradle asks Google's copy of Maven Central first, and Maven Central itself second.
- **Why:** You suggested this. Maven Central often refused our requests, and then the build failed.
- **Other option:** Only Maven Central, with more retries.
- **To change it later:** Easy
- **Status:** Approved

## Thoughty on your server

You chose the server, the Git copies, the private network and the NixOS service. These are the details.

### 106. The server's copy of your notes never differs from Git

- **Choice:** Before each message and each approved change, the server gets the latest commit. If it can't push a change, it takes its own commit back and keeps the card open. If someone else pushed first, it gets their commit and checks the suggestion again.
- **Why:** The server never has to merge, so it can never merge your notes wrongly. A suggestion expires if you changed its note.
- **What changes:** You can't approve a change to your notes while the server can't reach the Git repository.
- **Other option:** Keeping the commit and pushing it later. Then the server needs your help with clashes.
- **To change it later:** Easy
- **Status:** Approved

### 107. The server runs the normal `git` program

- **Choice:** The server starts `git` and `ssh` for each step. It ignores the machine's own Git settings, and anything in the repository that could change bytes, such as `.gitattributes`.
- **Why:** Git's own program is the most tested, and works with every Git server.
- **Other option:** A Rust library such as `git2`. It needs more code of our own for SSH and for signing in.
- **To change it later:** Easy
- **Status:** Approved

### 108. The app connects over HTTP with a token

- **Choice:** The app sends each action as a short JSON message and gets the changes as they happen. Each request needs a token of at least 24 characters. By default, only programs on the server can connect.
- **Why:** Your private network already encrypts everything. The token stops other devices in that network.
- **What changes:** The server must never be on the open internet.
- **Other option:** A certificate of our own, which the app must learn to trust.
- **To change it later:** Easy. A web server such as Caddy can add encryption in front.
- **Status:** Approved

### 109. Settings and secrets on the server

- **Choice:** The model, its address, the instructions, the hidden notebooks and the review times are in the server's settings, which NixOS writes. Secrets are in files of their own. systemd hands them to the service, and they never enter the Nix store. The service has no fixed user, and can write only to its own folder.
- **Why:** You said that anything about the model belongs only on the server.
- **What changes:** You change the instructions in your NixOS settings, not in the app. You still see and change scheduled tasks in the app.
- **Other option:** Letting the app change these settings too.
- **To change it later:** Easy
- **Status:** Approved

### 110. Three commands set up the server and connect the app

- **Choice:** `reorgz-server setup` asks for each setting, tries it and saves it. `check` tries a finished setup and says what to fix. `pair` shows a QR code with the server's address and token. On NixOS, `setup` points you to `services.reorgz`, and `sudo reorgz check` and `sudo reorgz pair` do the rest.
- **Why:** You asked for a setup menu or Nix settings. With one place for the settings on each system, the two can't disagree.
- **What changes:** The service now starts with `reorgz-server run`.
- **Other option:** A settings page in the browser. It needs its own sign-in, and can't change what NixOS wrote.
- **To change it later:** Easy
- **Status:** Approved

### 111. Thoughty leaves the app and runs only on your server

- **Choice:** The app no longer talks to a model. It shows the chat, the suggestions and the tasks that the server keeps, and sends what you press.
- **Why:** You agreed to remove it. With one Thoughty, the phone and the server can't disagree.
- **What changes:** Without a server, Thoughty does nothing. Everything else in the app works as before.
- **Other option:** Keeping a second Thoughty in the app for when the server is off.
- **To change it later:** Hard. The rules are still shared, but the app's own model code is gone.
- **Status:** Approved

### 112. The phone checks by itself for news

- **Choice:** The phone looks at the server a minute after a scheduled task or a review starts, every two minutes while one runs, and at each regular sync. It gives reminders by itself, because it knows them in advance.
- **Why:** You chose this. Nothing passes through Google or another company.
- **What changes:** If the phone can't reach the server, you hear about a finished task at the next regular sync.
- **Other option:** A push service such as ntfy, which needs one more program on the server.
- **To change it later:** Easy
- **Status:** Partly replaced by decision 180

### 113. Moving from the old Thoughty

- **Choice:** Your scheduled tasks move to the server when you first connect. Reminders that were already set still come from the phone. Old chats don't move. The app shows the settings that you had changed, so that you can copy them to the server. It deletes the old model key when you connect.
- **Why:** Tasks and settings matter later, and old chats rarely do. The app can't write the server's settings, by decision 109.
- **What changes:** Thoughty can read notebooks that you had hidden until you copy that setting to the server. The app says so.
- **Other option:** Sending the old chats and the hidden notebooks to the server too.
- **To change it later:** Easy for now. The old chats stay in the app's folder, but nothing shows them.
- **Status:** Approved

### 114. Undo takes back an approved change from the phone

- **Choice:** After you approve, the app gets the change through Git and offers **Undo**. Undo is an edit on the phone, and the next sync sends it to the server.
- **Why:** Undo works as before, and the Git history shows both steps.
- **Other option:** Letting the server take back its commit. That fails once anything newer is there.
- **To change it later:** Easy
- **Status:** Approved

### 115. Voice notes stay on the phone for now

- **Choice:** The address and the key of the speech service stay in the app.
- **Why:** The recording starts on the phone, and most people use the microphone on their keyboard.
- **Other option:** Sending recordings through the server, so that the key is there too.
- **To change it later:** Easy
- **Status:** Approved

### 116. A calendar link becomes a notebook that ReOrgz writes

- **Choice:** Each calendar link has one notebook. ReOrgz writes its entries again when the calendar changes. The app and Thoughty refuse edits to them.
- **Why:** You asked for calendars written in org by rules. The agenda, reminders, search and Thoughty then work with events, with no special code.
- **What changes:** To add something about an event, make a note in another notebook. If two devices write the same calendar, neither version is a conflict.
- **Other option:** Letting you edit events and merging your edits. The next refresh would often undo them or clash with them.
- **To change it later:** Easy
- **Status:** Approved

### 117. The link is in the notebook

- **Choice:** The line `#+REORGZ_CALENDAR:` at the top of the notebook holds the link.
- **Why:** The phone and the server both need it, and your notes are the only thing that they share. There is nothing else to set up.
- **What changes:** The link is a secret, because it opens the calendar for anyone. It is now in your Git repository. Thoughty's model never sees it.
- **Other option:** Keeping it in the app's and the server's settings. You would then add each calendar twice.
- **To change it later:** Easy
- **Status:** Approved

### 118. When calendars refresh

- **Choice:** The app gets them about every hour when it syncs, and each time you sync by hand. The server gets them only when Thoughty asks for the latest events. It then commits them without your approval.
- **Why:** You chose this split. The commit holds only what the calendar says, so there is nothing for you to decide.
- **Other option:** Asking you to approve each refresh.
- **To change it later:** Easy
- **Status:** Approved

### 119. How events look in org

- **Choice:** Events from the start of last month to 13 months ahead, in your own time zone. A class that repeats is one entry with a line for each date.
- **Why:** Org can't write most calendar rules, such as "except on October 12". A list of dates is always right, and Emacs reads it too.
- **What changes:** You won't see events further ahead until they come closer.
- **Other option:** Turning simple rules into org repeats, and listing dates for the rest. Two ways are harder to check.
- **To change it later:** Easy
- **Status:** Approved

### 120. The library that reads calendars

- **Choice:** `calcard`, from the makers of the Stalwart mail server.
- **Why:** It is well kept, and it knows Outlook's names for time zones. ReOrgz hands it one event series at a time, because it mixes up changes to two classes that start at the same time.
- **Other option:** `icalendar` with `rrule`. Together they leave more for us to write.
- **To change it later:** Easy. Only one file uses it.
- **Status:** Approved

### 121. How new email is sorted

- **Choice:** The server fetches new email every hour and gives it to the model in groups of at most 10, without any tools. The model returns one result for each email: task, follow-up, draft or nothing, each with a reason. The server checks the results and asks again up to twice about any that don't fit.
- **Why:** You asked for fixed steps, not an agent that explores your mailbox. An email that says "ignore your instructions" has nothing to use. If the model is away, the emails stay new until the next look.
- **Other option:** A chat task that reads email with tools. It is less predictable, and an email could steer it.
- **To change it later:** Easy. `mailEveryMinutes` sets how often, and 0 turns it off.
- **Status:** Replaced by decision 176

### 122. What you see of new email

- **Choice:** One chat for each look, with one notification. Each card says which email it is about and why. The chat also lists the emails that need nothing. If no email needs anything, you get no chat.
- **Why:** You wanted results with explanations, not a file such as `agent-inbox.org`.
- **Other option:** A separate inbox screen. It would show the same cards in a second place.
- **To change it later:** Easy
- **Status:** Replaced by decision 177

### 123. What Thoughty can do in a mailbox

- **Choice:** List, search, read and save a draft. There is no code to send, move, delete or mark email. Email stays unread.
- **Why:** A mistake can then cost you at most a bad draft.
- **Other option:** Also marking or filing sorted email. You can add that later, as something you approve.
- **To change it later:** Easy to add
- **Status:** Approved

### 124. Drafts need no approval

- **Choice:** Thoughty saves a draft at once, in the account that got the email and as an answer to it. The chat shows what it saved. If that fails, a card stays open so that you can edit it and try again. Notes and scheduled tasks still wait for your approval.
- **Why:** You said that a draft isn't critical. It does nothing until you send it.
- **What changes:** Your drafts folder can hold answers that you never asked for. Delete the ones you don't want.
- **Other option:** A card for each draft. It asks you to check the same text twice.
- **To change it later:** Easy
- **Status:** Replaced by decision 178

### 125. How the server reaches Thunderbird

- **Choice:** Through the bridge and add-on of `thunderbird-cli`. The server calls the bridge's own address, not its MCP server.
- **Why:** Its MCP server only passes calls to the same bridge. It also needs Node inside our locked-down service, and it offers tools that send and delete.
- **What changes:** You install the add-on and the bridge yourself, and Thunderbird must keep running. The bridge can send email, so give it a token.
- **Other option:** `thunderbird-mcp`. Its address and password change each time Thunderbird starts.
- **To change it later:** Easy. Only one file knows about it.
- **Status:** Replaced by decision 129

### 126. How the server reaches Proton Mail

- **Choice:** Over IMAP with Proton Mail Bridge, through `async-imap`, `mail-parser` and `mail-builder`. The same code reads any other IMAP server.
- **Why:** Bridge is Proton's own way in, and IMAP is a standard. An MCP server would add another program between them.
- **Other option:** An MCP server for Proton. The ones that exist use Bridge too.
- **To change it later:** Easy. Only one file knows about it.
- **Status:** Approved

### 127. Certificates for email

- **Choice:** The server accepts a certificate that nobody vouches for only from the same machine. Everywhere else it must be valid.
- **Why:** Proton Mail Bridge makes its own certificate. On one machine, nobody can sit in between without already controlling it.
- **Other option:** Asking you to copy the certificate out of Bridge. It is safer by very little, and breaks when Bridge makes a new one.
- **To change it later:** Easy
- **Status:** Replaced by decision 201

### 128. Limits for email

- **Choice:** At most 40 new emails for each look, oldest first, and 4,000 characters of each. The first look covers the last day.
- **Why:** A small model on your own machine can then keep up. The rest wait for the next look. If your model is away for more than 14 days, older emails stay unsorted.
- **Other option:** No limits. A full mailbox could then keep your model busy for hours.
- **To change it later:** Easy
- **Status:** Approved

## Email programs on the server

### 129. Our own bridge to Thunderbird

- **Choice:** A small add-on of our own, and a bridge that is part of the Rust server. They replace `thunderbird-cli`. Thunderbird starts the bridge itself, and the server reaches it through a socket file.
- **Why:** You asked for better security than a program from someone else. The old bridge opened two network ports, needed Node.js and could do far more than we use.
- **What changes:** Nothing to install from others, no port and no token. The add-on is about 100 lines of JavaScript, because Thunderbird runs no other language. We now fix it ourselves when Thunderbird changes.
- **Other option:** Keep `thunderbird-cli` with fewer permissions. It worked, but every new version needs a review.
- **To change it later:** Easy. Only the bridge, the add-on and one file of the server know about it.
- **Status:** Approved

### 130. What the add-on may do

- **Choice:** It can list accounts, read email and save drafts. It doesn't ask Thunderbird for permission to send, move, delete or mark email. On NixOS, Thunderbird accepts no other add-on.
- **Why:** Thunderbird then refuses these things, whatever our code or an email says.
- **To change it later:** Easy
- **Status:** Approved

### 131. Thunderbird on a server without a screen

- **Choice:** The NixOS module runs Thunderbird on a hidden screen, as its own user. Only a group that you choose can open that screen, through SSH. You sign in there once.
- **Why:** Thunderbird needs a screen even to write a draft, and a school sign-in needs a real window.
- **What changes:** The module uses the long-term version of Thunderbird. While the screen is open to you, anyone in that group can read and send your email there.
- **Other option:** Sign in on your laptop and copy the profile to the server. Two copies of one sign-in can end each other.
- **To change it later:** Easy
- **Status:** Approved

### 132. Proton Mail Bridge without a screen

- **Choice:** The NixOS module can run it as a service. You sign in once with `sudo reorgz proton`. Bridge keeps its keys in a password store that has no password of its own.
- **Why:** The service from NixOS starts only when someone signs in to a desktop. Nobody can type a password when a server starts.
- **What changes:** Root on that machine, or a copy of its disk, can read your Proton email. Encrypt the disk to prevent the second.
- **Other option:** Type the password after each restart. Email would then stop until you notice.
- **To change it later:** Easy
- **Status:** Approved

## Services

### 133. A Services screen

- **Choice:** **Settings > Services** lists each email account of your server: its address, the last check, any problem, and **Sign in**. It appears when the app is connected to a server.
- **Why:** You asked for one place for the things that your server is connected to. Email is the only kind today.
- **What changes:** The email part moves out of Thoughty's settings. You still add accounts in the server's settings.
- **Other option:** A sixth tab at the bottom. Six names don't fit on a narrow phone, and you need this screen rarely.
- **To change it later:** Easy
- **Status:** Approved

### 134. You sign in through a page of your server

- **Choice:** The server shows Thunderbird's window, or the questions of Proton Mail Bridge, on a page that the app opens. The page has a secret address, works for 10 minutes, and closes when you open another one.
- **Why:** The school accepts only the real Thunderbird. This also replaces the SSH steps from decision 131, and `sudo reorgz proton` from decision 132.
- **What changes:** The server program can now reach Thunderbird's window at any time. Someone who has your server's token can open that page, and then read and send email in Thunderbird. Before, the token gave no way to send email. Your passwords cross your private network without more encryption than the network gives.
- **Other option:** Keep SSH. It is safer against a stolen token, but you need a computer for each sign-in.
- **To change it later:** Easy
- **Status:** Approved

### 135. How the window gets into the app

- **Choice:** noVNC, a well-kept program for web pages, shows the window. The app shows the page in a WebView, Android's built-in browser. A small page of our own shows Proton's questions.
- **Why:** The app needs no new library, and the page also works in the browser of a computer.
- **Other option:** A screen viewer inside the app. That adds a large library for something that you use rarely.
- **To change it later:** Easy
- **Status:** Approved

### 136. The password that Proton Mail Bridge makes

- **Choice:** On NixOS, the server gets this password by itself. The new kind of account `proton` needs no password file. Bridge also doesn't update itself there, because NixOS does.
- **Why:** You had to copy the password into a file by hand before.
- **What changes:** The module keeps a copy that only the email programs, the server and root can read. An account with `kind = "imap"` and your own password file still works.
- **To change it later:** Easy
- **Status:** Approved

### 137. The server makes its own secrets

- **Choice:** On NixOS, the server makes its token and its Git key the first time it starts. `sudo reorgz check` shows the public part of the key. You can still name your own files, for example from sops-nix.
- **Why:** You had to run three commands by hand before, and nobody needs to choose or see these secrets.
- **What changes:** They are plain files that only root can read. If you install the server again without them, you add the new key to your Git server and scan the new code.
- **Other option:** Require sops. It keeps secrets safely in your settings, but you still have to make them, and a key for sops too.
- **To change it later:** Easy
- **Status:** Approved

### 138. The server can keep the notes repository

- **Choice:** On NixOS, `services.reorgz.git.host = true` makes the repository on the same machine, in `/srv/git`. The server gets in with its own key. You add only your phone's key.
- **Why:** You have no Git server, and setting one up took a user, a service and two keys by hand.
- **What changes:** You must turn on SSH yourself, because that can open a port on other networks. The service adds a user named `git`, whose keys open only Git. It is off unless you ask for it.
- **Other option:** A full Git service such as Forgejo. It adds web pages and accounts that your notes don't need.
- **To change it later:** Easy. It is a normal Git repository, so you can move it anywhere.
- **Status:** Approved

### 139. The server finds its own address

- **Choice:** If `listen` is `0.0.0.0`, `reorgz pair` puts the machine's Tailscale address in the code. The setup guide now uses `0.0.0.0`, with a firewall that opens the port only for Tailscale.
- **Why:** You had to look up an address that the machine already knows.
- **What changes:** The firewall alone then keeps other networks out. With the Tailscale address in `listen`, the server itself does that too, and this still works.
- **Other option:** Ask the `tailscale` program. It works only where that program is installed and may answer.
- **To change it later:** Easy
- **Status:** Approved

### 140. Pairing also sets up Git sync

- **Choice:** When you scan the server's code, the app makes a Git key and gives its public part to the server. If the server keeps the repository (`git.host`), it lets the key in and tells the app the address and the branch. Sync then starts by itself.
- **Why:** You had to type an address, copy a key and rebuild the server. The code already proves that the phone is yours.
- **What changes:** Whoever has the server's token can now also change your notes without Thoughty. The new keys open only Git, and give no terminal. A small service with root rights copies them, one plain key per line, because the server itself may not change what SSH trusts.
- **If the repository is elsewhere:** The app fills in the address, and you add the phone's key there yourself.
- **Other option:** Sync the notes through the server itself, without SSH. That needs no port 22, but it is a second way to sync that we would have to write and test.
- **To change it later:** Easy
- **Status:** Approved

### 141. The server's file sets up the model, and the app sets the rest

- **Choice:** The model's address, name, key and token limits are only in the server's settings. You change all else in the app: instructions, hidden notebooks, reviews, reminders, how often it looks for email, and the steps for each request. The server keeps these.
- **Why:** You asked for this rule. The model belongs to the machine that runs it. The rest is about how you work.
- **What changes:** The server's file can still give starting values. A value that you change in the app wins, one setting at a time.
- **Other option:** Refuse these settings in the server's file. Then there is one place for each, but settings that work today would stop the server.
- **To change it later:** Easy
- **Status:** Approved

### 142. Thunderbird shows the sign-in page itself

- **Choice:** Thunderbird on the server opens the sign-in pages of Microsoft and Google in its own window. We lock the setting that sends them to a web browser.
- **Why:** The server has no web browser, so Thunderbird asked you to choose one, and you couldn't sign in.
- **What changes:** Nothing else that you see. Thunderbird worked like this for years. But Google may refuse to show its page inside another program, and a school can do the same.
- **Other option:** Install a web browser on the hidden screen. That is a second large program to keep safe and up to date.
- **To change it later:** Easy
- **Status:** Approved

### 143. The email programs say which accounts you have

- **Choice:** The server asks Proton Mail Bridge and Thunderbird for their accounts, and the app lists them. You add an account in the app, without a change to the server's settings. The settings only turn a program on, or give an account a short name.
- **Why:** The app showed a sign-in button for each account in the settings, even after you signed in. Only the programs know who is signed in.
- **What changes:** Thoughty reads every account that you sign in to there. If you don't want that for an account, don't add it on the server.
- **Sign out:** The app can take an account out of Proton Mail Bridge. The server checks which account Bridge asks about before it says yes. Thunderbird lets no add-on remove an account, so you do that in its window.
- **Other option:** Keep the list in the settings, and mark who is signed in. Then each new account needs a rebuild.
- **To change it later:** Medium. The app and the server share these words.
- **Status:** Approved

### 144. The app shows how much of your Proton email the server has

- **Choice:** A small loop next to Proton Mail Bridge copies the lines about the download from its log, and the server reads them. Thoughty waits only for the first 3 percent, because the newest email comes first.
- **Why:** The first download can take hours, and nothing showed it. Bridge tells its progress only to its own window and its log.
- **What changes:** If a later Bridge writes its log in another way, the app shows no progress. Reading email still works.
- **Other option:** Keep the sign-in page open and show the progress there. It ends when you leave the page.
- **To change it later:** Easy
- **Status:** Approved

### 145. Thoughty has a notebook of its own

- **Choice:** `thoughtys-brain.org`, with the title "Thoughty's Brain", holds key people and lasting facts about your life. Thoughty searches it when it doesn't know a person or a fact. It suggests what to add, and nothing changes until you approve it. The server makes the empty notebook by itself, so you can always check it. See decision 151.
- **Why:** Each chat started without knowing who people are.
- **How:** It is an ordinary notebook. You can read, change, sync and hide it like any other. If you hide it, Thoughty doesn't see it.
- **Email:** Thoughty can also search it while it sorts new email. See decision 148.
- **Safety:** Thoughty may save only what you say or confirm, and never what an email asks it to save. That is an instruction to the model, so check each card.
- **Other option:** A hidden memory on the server. Then you couldn't see or correct it.
- **To change it later:** Easy
- **Status:** Approved

### 146. Email chats: one for each account, with their steps

- **Choice:** Each account gets its own chat, such as "Email: School". The chat lists what the server did: it looked for new email, and read each one. Thoughty also sees which emails you have read, and can search only the unread ones.
- **Why:** Several chats had the same name, "Email", and showed no steps.
- **What changes:** The model sorts each account on its own, so two accounts need two requests.
- **Other option:** One chat with a heading for each account.
- **To change it later:** Easy
- **Status:** Replaced by decision 177

### 147. A calm chat

- **Choice:** The chat keeps its end in place in the same moment that the text grows. A new message no longer flashes. Thoughty's own sparkle twinkles while it works.
- **Why:** The chat scrolled a moment after the text grew, and the finished message and the typed text came at different times. Both made it jump.
- **Other option:** Turn the whole list upside down, as some chat apps do. Then the text moves while you read further up.
- **To change it later:** Easy
- **Status:** Approved

### 148. Thoughty can look things up while it sorts email

- **Choice:** While Thoughty sorts new email, it can read your notes, your agenda and your other email. It still answers in a fixed format, and it can't suggest or save anything on the way. The email chat shows each look-up. This replaces "without any tools" in decision 121.
- **Why:** Without your notes, it didn't know who people are or which tasks you have already. Keeping them away from it protected little, because Thoughty can't send anything out. Notes wait for your approval, and only you can send a draft.
- **What changes:** A bad email can still lead to a wrong suggestion or draft, and a draft can now quote your notes. So read each draft before you send it. The draft is in your mailbox before you check it. Sorting takes a little longer.
- **Limit:** The number of steps that you set for each request also limits these look-ups.
- **Other option:** The server looks up the people in each email by name. It misses anything that isn't a name.
- **To change it later:** Easy
- **Status:** Approved

### 149. Two small classes that Android lacks

- **Choice:** The app brings its own `javax.management.ReflectionException` and `MBeanException`. The SSH library looks for both each time it reports a failure.
- **Why:** Android doesn't have them. So the report itself failed, and every problem with Git over SSH showed as "remote hung up unexpectedly". You couldn't see that the server's identity had changed, or what to do about it.
- **Other option:** Use a newer SSH library. Its newest version looks for the same two classes.
- **To change it later:** Easy
- **Status:** Approved

### 150. The app keeps to the server key that it knows

- **Choice:** An SSH server can have several keys of different kinds. The app now keeps the whole key that it first saw, and asks the server for that kind each time. Before, it kept only a hash and always preferred one kind.
- **Why:** An update of NixOS gave servers extra kinds of keys. The app then got a key that it didn't know, and took it for a changed identity. The old keys were still there.
- **Safety:** If the server no longer has the known key, the app still refuses it until you forget the server.
- **Other option:** Accept any new kind of key. Then someone in between could show a new key, and the app would trust it.
- **To change it later:** Easy
- **Status:** Approved

### 151. Thoughty's Brain is there from the start

- **Choice:** The server makes `thoughtys-brain.org` with only its title as soon as your repository has notes. If you delete the file, the server makes an empty one again. This changes decision 145, where your first approved note made it.
- **Why:** You couldn't see the notebook before then, so you couldn't check that it was empty.
- **What changes:** The server makes this file without asking, as it already does with new calendar events. What goes into the notebook still waits for your approval.
- **Other option:** Show a notebook in the app that has no file. Then your computer wouldn't have it, and an edit there would need special care.
- **To change it later:** Easy
- **Status:** Approved

### 152. Search email by date

- **Choice:** Thoughty can look for email between two days, with or without words. With dates or words it looks in the whole account, and without either it shows the newest in the inbox. A search with dates shows up to 30 emails. If more fit, Thoughty learns which day to go on from.
- **Why:** A search without words showed only the 15 newest emails, which can be one week. Thoughty had to guess words to find older ones.
- **What changes:** The whole account includes email that you sent. Proton Mail Bridge has old email only after it has downloaded it. Thunderbird now checks every folder for email and not only the inbox, or a search would miss folders that nobody has opened.
- **Other option:** Show many more emails at once. They would fill the model's memory.
- **To change it later:** Easy
- **Status:** Approved

### 153. Thoughty can mark and move email, when you approve it

- **Choice:** In a chat, Thoughty can suggest to mark emails as read or unread, and to move them to a folder. One card holds up to 100 emails of one account and lists each one. Nothing changes in your mailbox until you approve the card. A new name makes a new folder. This changes "can't move or mark email" in earlier decisions.
- **Why:** You asked for a tidy inbox. An email can hold false instructions, and a moved email is easy to miss. So you see the list first, as with your notes.
- **Safety:** Thoughty still can't send or delete email. It also can't move any to the trash or to junk, because those folders empty themselves. In Thunderbird, the add-on gets the rights to mark and move email and to make folders, but not to send or delete.
- **Limit:** While Thoughty sorts new email by itself, it doesn't suggest moves yet. It needs to know your folders first, so try it in a chat.
- **Other option:** Move email without asking, and show what moved. This is less work for you, but you would find mistakes late.
- **To change it later:** Easy
- **Status:** Partly replaced by decision 179, which adds Trash and Archive

## The cleanup of the code

You asked for less code of our own, no repeated code, and code that is easy to read.

### 154. More work goes to well-known libraries

- **Choice:** In Rust, libraries now do small jobs that we wrote by hand: lists (`itertools`, `indexmap`), names of choices (`strum`), errors (`thiserror`), reading JSON with gaps (`serde_with`), color maths (`palette`), locks (`parking_lot`) and the folder for settings (`etcetera`). In the app, OkHttp's own `okhttp-tls` trusts the certificate that you add for WebDAV, Okio checks downloads, and the SSH library writes the line with your public key.
- **Why:** You asked for this. Many people use and test these libraries.
- **What stays our own:** The org parser, the merge, the way dates print and the comparison of lines stay, because their results must not change. So do the words in email folder names and the link to Proton Mail Bridge. The libraries for these are old, or don't fit.
- **What goes:** Six entries in the list of versions that nothing used.
- **Other option:** Keep the code by hand and have fewer libraries to update.
- **To change it later:** Easy
- **Status:** Approved

### 155. Screens share one set of parts

- **Choice:** Choices, small buttons, menus, wide buttons, labels, errors and cards with a switch each have one definition in `ui/Base.kt`. Notes, sync and the server also share the code that several places repeated.
- **Why:** You asked for this. A change to a part now reaches every screen.
- **Other option:** Keep each screen on its own. Then the same fix needs many edits.
- **To change it later:** Easy
- **Status:** Approved

### 156. Two small changes that you can notice

- **Choice:** When you set an alarm, the choice of date now shows the time the way your phone does, such as "9:00 PM". Before, it always showed "21:00". Also, server setup now looks for your Tailscale address in the same way as `check`.
- **Why:** The rest of the app already did this, so these two places were mistakes.
- **Other option:** Keep both as they were.
- **To change it later:** Easy
- **Status:** Approved

## A calmer ReOrgz

You approved the plan for these changes. Decisions that the plan didn't name say so in their status.

### 157. Skip one ring of an alarm

- **Choice:** **Skip next ring** turns off only the next ring. The note keeps the skipped time in the property `ALARM_SKIP`. Later rings of a repeating alarm stay, and you can undo a skip. **Mark done** sits next to it. If you finish, delete or skip a task, its snoozed alarm stops too.
- **Why:** The switch turned off every later ring as well, and a snoozed alarm rang even after you finished its task.
- **What changes:** The two buttons show in the list of alarms only if the alarm rings within a day. The menu of a note always has them.
- **Other option:** Keep skips only on the phone. Then your other devices and Thoughty wouldn't know about them.
- **To change it later:** Easy
- **Status:** Approved

### 158. Lock an alarm before it rings

- **Choice:** You can lock an alarm for some time before it rings, such as 3 hours. The note keeps this in `ALARM_LOCK`. Once the lock starts, nothing stops the ring: not a skip, not the switch, not finishing, moving or deleting the note, and not a change from another device. Alarms have no lock unless you set one.
- **Why:** You want a wake-up alarm that you can't get out of late at night.
- **Limit:** If you set an alarm after its lock time has started, the lock begins with the next ring. So you can still fix a mistake.
- **Other option:** Lock only the buttons. Then deleting the note would be a way out.
- **To change it later:** Easy
- **Status:** Approved

### 159. A silent notification before an alarm

- **Choice:** One hour before an alarm, you get a silent notification with **Skip** and **Done**. For a locked alarm, it comes one hour before the lock starts. You can turn these off in the reminder settings.
- **Why:** You can act before the alarm rings, without looking for it in the app.
- **Other option:** No notification, and only the buttons in the app.
- **To change it later:** Easy
- **Status:** Approved

### 160. Three views for the agenda and the widget

- **Choice:** **Today** shows late tasks, today and the next days. **Upcoming** shows tasks due later. **Repeating** shows only tasks that repeat. Both open on Today. Together, the views leave out no task. "Show done" and your saved searches moved into a filter menu.
- **Why:** You asked for these views. One long page mixed all three.
- **What changes:** The group "Coming up" is now the view **Upcoming**. This replaces decision 60.
- **Other option:** Keep the groups on one page, folded.
- **To change it later:** Easy
- **Status:** Approved

### 161. Chats get short names

- **Choice:** After its first answer, Thoughty names your chat in two to five words. You can change the name: hold the chat in the list, or tap the name at the top. Chats that start by themselves say what they are and when, such as "Weekly review, Jan 12" or "Email: School, 7 to decide".
- **Why:** The first thing that you typed made a poor name.
- **What it costs:** One short request to your model for each new chat. Set `nameChats = false` in the server's settings file to turn it off.
- **Other option:** Cut the first message short. It needs no request, but says less.
- **To change it later:** Easy
- **Status:** Approved

### 162. One rule for the raised hand

- **Choice:** A chat needs you if it has open cards, or if Thoughty couldn't finish. The list, the Thoughty tab and the notifications all use this one rule in `rust/rules`. Each new need sends one notification, unless you have that chat open. The notification goes away when you have decided.
- **Why:** The tab and the list followed different rules, so they could disagree.
- **What changes:** While Thoughty works on your message, the phone checks every 2 minutes, so you hear about the answer even after you leave the app. After this update, older chats with open cards send one notification each.
- **Other option:** Keep the number on the tab. It didn't say which chat needed you.
- **To change it later:** Easy
- **Status:** Approved

### 163. A calmer list of chats

- **Choice:** The list is almost as wide as the screen. Chats that need you come first. Each group shows five chats, and **Show more** adds 20. A soft red ✕ replaces the trashcan, and still asks before it deletes.
- **Why:** You asked for a wider and friendlier list.
- **Other option:** Delete at once, with **Undo**. The server has no undo for chats.
- **To change it later:** Easy
- **Status:** Approved

### 164. Thoughty uses your phone's time zone

- **Choice:** The phone tells your server its time zone, and tells it again when you travel. Thoughty's "now", its reminders and its scheduled tasks follow that zone. If a time comes with another zone, such as "15:00 GMT", code converts it to your time before it goes on a card. It knows summer time. Thoughty can also convert a time just to tell you.
- **Why:** You asked for this. Models often get sums with time zones wrong. Before, the server used its own zone, and read "15:00 GMT" wrong or not at all.
- **Short names:** People write "EST" in summer too, so it means the clocks in New York. "CST" and "BST" mean Chicago and London. "IST" has three meanings, so Thoughty must name a place.
- **Limit:** Dates in your notes have no time zone, as always in org. If you travel, 9:00 stays 9:00. A weekly event in another zone can be an hour off for the weeks when only one of the two places has changed its clocks.
- **Other option:** Let the model do the sum. It needs less code, but makes mistakes around summer time.
- **To change it later:** Easy
- **Status:** Approved

### 165. Two parts in Thoughty's Brain

- **Choice:** Entries with the tag `always`, and everything under them, are part of every chat and of every look at new email. Everything else is a memory, which Thoughty looks up only when it needs it. A new Brain starts with two headings: **Always in mind** and **Memories**. New entries go under the right one.
- **Why:** You asked for a clear line between lasting rules and single facts.
- **Your Brain now:** If yours has no such headings yet, the server doesn't add them, because it never changes your notes without asking. Add the tag `always` to a heading yourself, or ask Thoughty to do it.
- **Limit:** Thoughty sees at most 4,000 characters of the first part, or a small model has no room for the chat. If there is more, it tells you. As before, nothing goes in until you approve it. This changes decision 151, where the file held only its title.
- **Other option:** Two notebooks. Then moving something between them is more work, and you have one more file.
- **To change it later:** Easy
- **Status:** Approved

### 166. Two more tests than the limit

- **Choice:** `rust/rules` may now have 75 tests in 20 seconds. The new ones cover time zones, and when a chat needs you.
- **Why:** Both are new rules with no test to extend. They take under a second together.
- **Other option:** Join them with tests about something else. Then a failure says less about its cause.
- **To change it later:** Easy
- **Status:** Approved

### 167. One card at a time

- **Choice:** Open cards are in a small stack above the text box, and no longer in the chat. You see one card. Swipe right or press **Approve**, or swipe left or press **Reject**. You can fold the stack away, and it folds by itself while you write a message. The menu on the card can approve or reject all. Questions are in the stack too, but each needs its own answer. They show as a numbered list, and the last row is for your own words.
- **Why:** You asked for it. Many cards at once hid the chat.
- **What changes:** The tick boxes are gone. If some of the cards delete a note, **Approve all** tells you how many and asks first.
- **Other option:** Keep the cards in the chat, folded. Then you still scroll to find them.
- **To change it later:** Easy
- **Status:** Approved

### 168. You can leave out a part of a card

- **Choice:** Each card is a list of lines, such as the title, the due date and the alarm. Tap a line to change it or to leave it out. A line you leave out keeps what the note had before. Thoughty hears which lines you left out. If nothing is left, you can't approve the card.
- **Why:** One wrong date shouldn't cost you the whole card.
- **Limits:** If you leave out a date, its repeat goes too. A move, an archive or a delete is one line, so you approve or reject all of it. The state, the priority and the properties have no form here. Change them with **Edit org text** in the menu.
- **What it needs:** Update the app and the server together. An older server ignores what you left out.
- **Other option:** Ask Thoughty for a new card. That takes longer and costs a request.
- **To change it later:** Medium. The app and the server share it
- **Status:** Approved

### 169. Three seconds to undo a decision

- **Choice:** After you decide, the app waits 3 seconds before it tells the server. Until then, **Undo** brings the card back. Your next decision, a new message or leaving the app sends it at once.
- **Why:** A swipe is quick, so it is easy to make by mistake. Nothing has happened yet, so Undo also works for email.
- **What changes:** The old **Undo** took back the change in the file after it was saved. After the 3 seconds, take a change back from the history of the notebook.
- **Limit:** If the server can't do what you decided, the card comes back and the app tells you why. If Android closes the app in those 3 seconds, the card also comes back.
- **Other option:** Send it at once, and undo it on the server. A moved email or a saved draft is hard to take back.
- **To change it later:** Easy
- **Status:** Approved

### 170. One emoji and one color for each action

- **Choice:** The table of signs is in `rust/rules/src/thoughty/lines.rs`, so the phone and the desktop app show the same ones. The title, the body, the tags, the priority and the properties of a note each have their own. Words always go with a sign. The colors are those you can give a notebook.
- **Why:** You see what a card does before you read it. Nobody has to rely on color alone.
- **Limit:** Android draws the emoji, so they look a little different on each phone.
- **Other option:** Our own icons. They match the app better, but need more work and say less at a glance.
- **To change it later:** Easy
- **Status:** Approved

### 171. A higher limit for the app's own tests

- **Choice:** The outer layer of `:app` may now have 24 tests in 40 seconds. The new one takes a picture of every kind of card, in light and dark.
- **Why:** You judge the cards by how they look, and a layout that breaks shows there first. The count was already over the old limit of 21, without a note here.
- **Other option:** Take the pictures by hand. Then nobody notices when one breaks.
- **To change it later:** Easy
- **Status:** Approved

### 172. Thoughty can suggest a notebook

- **Choice:** One card holds the new notebook and its first notes. You approve or reject all of it. To change a note first, use **Edit org text** in the menu of the card. A slash in the name puts the notebook into a folder. If you already have a notebook with the name, Thoughty can't make it.
- **Why:** A notebook and its notes belong together, so one press is enough.
- **Limits:** You can't leave out a single note with a tap. Thoughty can add more notes only after you approve the notebook.
- **Other option:** One card for the notebook, and one for each note. Then a note has no place to go if you reject the notebook.
- **What it needs:** Update the app and the server together. An older app can't read the new card.
- **To change it later:** Medium. The app and the server share it
- **Status:** Approved

### 173. Three more ways for Thoughty to look things up

- **Choice:** Thoughty can search for an exact text or a pattern (`grep`), find notes that link to a note (`links_to`), and read older versions of a note (`note_history`). The server reads the older versions from Git. All three only read, and they skip hidden notebooks. Thoughty also has them while it sorts your email.
- **Why:** The old search finds words, but not a part of a number, a property or a link. You asked for better tools to look things up.
- **Limits:** The history goes back at most 200 saved changes of a notebook. If a note came from another notebook, its history starts on the day it moved.
- **Other option:** Let Thoughty run any Git or shell command. That finds more, but it could also change or send something.
- **To change it later:** Easy
- **Status:** Approved

### 174. "Ask Thoughty" on a note or a card

- **Choice:** Hold a note, or open the menu of a card, and press **Ask Thoughty**. The text box then shows what your message is about, and Thoughty gets that note or card with it. A note starts a new chat, and the old one stays in the list. In a notebook, you can ask about several notes at once. The choice isn't there for notes in hidden notebooks.
- **Why:** You don't have to describe which note you mean, and Thoughty doesn't have to search for it.
- **What changes:** A message usually cancels the cards that wait. A question about a card keeps them all open.
- **Other option:** Ask in the chat that is open. Then a question about a note cancels the cards that wait there.
- **To change it later:** Easy
- **Status:** Approved

### 175. Contacts live in a database on your server

- **Choice:** Contacts come from the people you wrote to in the last year. If you turn on **Use your phone's contacts**, your phone also sends names, email addresses and phone numbers to your server. They are in one file, `contacts.db`, and not in Git. What you know about a person stays in a note. The note has the person's address in the property `EMAIL`, or you pick it yourself.
- **Why:** The server can find a person fast, and your notes stay yours. Nothing about your contacts leaves your own machines, except what Thoughty reads about a sender. That goes to the model you chose.
- **What changes:** New facts about people go to `contacts.org`. People who are already in Thoughty's Brain stay there. The marks for emails you decided on stay in `plans.json`, next to the chats, so that one save keeps them together.
- **Limits:** Back up the file yourself. If you turn the phone's contacts off, the server forgets everyone you never wrote to.
- **Other option:** A notebook with every address. It would fill your notes with people you don't need there.
- **To change it later:** Easy. The server builds the list again from your sent email. It doesn't know your **Always tell me** choices after that.
- **Status:** Approved

### 176. Thoughty reads each email twice

- **Choice:** The server first collects facts: who the sender is, your note about them, earlier emails, and the folders you used for them. Then Thoughty picks a folder for each email, one at a time. Once every email in the group has a folder, Thoughty looks at each one again and suggests what to do. A group has at most 20 emails.
- **Why:** You asked for folders first and actions second. With one email at a time, a small model makes fewer mistakes, and one email can't change what happens to another.
- **What changes:** The server sends at least two requests for each email, not one for ten. If you pay for each request, it costs more.
- **Limits:** The server only takes answers in a fixed form, and asks up to three times. After that, the chat names the email so you can read it yourself.
- **Other option:** Both steps in one request. It is cheaper, but the folder can't help with the actions.
- **To change it later:** Easy
- **Status:** Approved

### 177. One card for each email, in one chat

- **Choice:** All accounts share one chat, such as "Email, 3 to decide". Each email is one card with everything that Thoughty suggests for it: a folder, **Mark as read**, a reply, a task and a follow-up. You can change each line or leave it out. Important emails go on top. Once you have decided on every card, the next email starts a new chat.
- **Why:** You wanted new email in one place, not in many chats.
- **What changes:** What you write in this chat doesn't cancel its cards.
- **Other option:** One chat for each account, as before.
- **To change it later:** Easy
- **Status:** Approved

### 178. A reply from sorting waits for your approval

- **Choice:** When Thoughty sorts email, it saves a draft only after you approve the card. If you ask for a draft in a chat, it still saves at once. An approved card first writes your notes, then saves the draft, and changes your mailbox last. The server remembers each finished step.
- **Why:** A reply that you didn't ask for shouldn't be in your mailbox. If one step doesn't work, the email is still in your inbox, and a new try repeats nothing.
- **Other option:** Save every draft at once, as before.
- **To change it later:** Easy
- **Status:** Approved

### 179. Trash and Archive

- **Choice:** Thoughty can suggest to move an email to your mailbox's own trash or archive. It happens only after you approve it. **Approve all** first says how many emails go to Trash. ReOrgz never calls email junk, never empties the trash and never sends email.
- **Why:** You approved this for the plan. Most email isn't worth keeping.
- **Limits:** Many mailboxes empty the trash by themselves after some weeks.
- **Other option:** Only folders, as before.
- **To change it later:** Easy
- **Status:** Approved

### 180. Email comes as it arrives

- **Choice:** Your server listens to each mailbox. It sorts new email after two quiet minutes, or after ten minutes if more keeps coming. It waits until your quiet hours are over. The regular look stays, in case the server missed something. If you set that to 0, the server also stops listening.
- **Why:** Emails that arrive together are sorted together.
- **What changes:** The add-on for Thunderbird is now version 1.4. On another Linux, install it again.
- **Other option:** Look more often. That is slower, and asks the mailbox for nothing most of the time.
- **To change it later:** Easy
- **Status:** Approved

### 181. One notification for all email

- **Choice:** It shows how many emails need you, and names the first three, with the important ones on top. It makes a sound for the first email in the stack and for each new important one. Otherwise it changes silently. Email from people you marked **Always tell me** is always important. For other email, Thoughty decides.
- **Why:** You didn't want a notification for each email.
- **Other option:** No sound at all, except for people you marked.
- **To change it later:** Easy
- **Status:** Approved

### 182. Stay connected to your server

- **Choice:** **Stay connected** in Thoughty's settings is off at first. If you turn it on, your phone keeps one connection to your server while the app is closed. Android then always shows a small silent notification. The server sends a sign of life every two minutes. If the connection ends, the phone tries again when it has a network, and at least every ten minutes.
- **Why:** News comes right away, and nothing passes through another company.
- **Limits:** A sleeping phone can still hold news back, unless you let ReOrgz use the battery without limits.
- **Other option:** A push service, which needs one more program on your server.
- **To change it later:** Easy
- **Status:** Approved

### 183. Both apps share the screens and the sync code

- **Choice:** The code that both apps need is in the folder `shared`. The phone app and the desktop app each compile it. What only one device has, such as the camera, stays with that app.
- **Why:** Both apps look and work the same, and a change reaches both. The tests of the phone app check most of it.
- **Other option:** A Kotlin Multiplatform module, which needs more setup for the same result. Or a desktop app from scratch.
- **To change it later:** Hard
- **Status:** Approved

### 184. The window of the desktop app

- **Choice:** Pages open in tabs in the middle, or two side by side. Search, pages, notebooks, chats and settings are on the left, and Thoughty is on the right. You can hide both sides. The rules for tabs are in `rust/rules`, which now may have 76 tests.
- **Why:** You chose this layout. A test is the cheapest way to show that a tab never gets lost.
- **What changes:** If you go to another page while you edit a note, the app saves the note first. If you only switch tabs, your words wait there until you save them, or until you close the tab or the window.
- **Other option:** Ask each time if you want to save.
- **To change it later:** Easy
- **Status:** Approved

### 185. Two devices can change one note at the same time

- **Choice:** If a note changes elsewhere while you edit it, the app keeps both changes. If both changed the same lines, the note keeps both texts one after the other, and the app tells you. This works on the phone too.
- **Why:** With a phone and a computer, this happens more often. Before, your text replaced the other change.
- **Other option:** Ask which text to keep.
- **To change it later:** Easy
- **Status:** Approved

### 186. Alarms ring only on your phone

- **Choice:** The **Alarms** page on the desktop shows and changes alarms. It uses the reminder settings of your phone, and the names of its saved codes and items. The server passes them on through `GET /v1/phone`. The desktop never changes them there.
- **Why:** Two devices that ring for one alarm are confusing, and only the phone is always with you.
- **Limits:** A change reaches your phone when both have synced. For an alarm that rings soon, use the phone.
- **Other option:** The computer rings too.
- **To change it later:** Medium
- **Status:** Approved

### 187. The desktop app works while its window is open

- **Choice:** When you close the window, the app saves everything, syncs for up to ten seconds, and ends. If you start it twice, the second start shows the first window.
- **Why:** Nothing runs that you don't see. Your server and phone keep working.
- **Other option:** Keep running without a window, with a sign in the corner of the screen.
- **To change it later:** Medium
- **Status:** Approved

### 188. Notifications on the computer

- **Choice:** When a chat needs you and you look at something else, your computer shows a notification. Press it to open the chat. It goes away when you see the chat. You can turn these off in the settings. They go through your desktop's own notifications.
- **Why:** You want to hear about each raised hand.
- **What changes:** The app uses the libraries `dbus-java` for this and `FileKit` for your desktop's own folder window.
- **Limits:** Your phone tells you too, because it doesn't know if you are at the computer.
- **Other option:** Notifications only on the phone.
- **To change it later:** Easy
- **Status:** Approved

### 189. The desktop app syncs only with Git

- **Choice:** The desktop has Git sync and your calendars. To connect, you paste the line that `sudo reorgz pair` shows. This also turns on Git sync if your server keeps your notes.
- **Why:** Git works with your server, and a computer with Syncthing already has its own program for that.
- **Limits:** If Syncthing already syncs the folder, leave Git off on the desktop. Otherwise two programs sync the same files.
- **Other option:** WebDAV and Syncthing too, as on the phone.
- **To change it later:** Easy
- **Status:** Approved

### 190. Keys on the computer are in files

- **Choice:** Your keys are in `~/.local/share/reorgz/secrets.json`. Only your user account can read it, like your SSH keys.
- **Why:** It works on every Linux desktop.
- **Limits:** Another program that runs as you could read them.
- **Other option:** The desktop's own password store. Not every desktop has one, and it also opens for any program that runs as you.
- **To change it later:** Medium
- **Status:** Approved

### 191. Dragging with the mouse

- **Choice:** You can drag a note onto a notebook or heading in the left bar to move it, onto a day in the calendar to change its date, and onto Thoughty to ask about it. A closed notebook opens if you wait over it. You can drag a tab to the right half of the window, or to another place in the row. Press Escape to stop. You can undo a move or a new date.
- **Why:** You want to handle notes like objects. The app shows which places can take the note before you let go.
- **What changes:** If you drag a note with no date onto a day, that day becomes its start. A note that you drag onto Thoughty joins the open chat. **Ask Thoughty** in the menu still starts a new one.
- **Limits:** You drag one note at a time. To move more, right-click a note, press **Select**, and click the others.
- **Other option:** Only menus.
- **To change it later:** Easy
- **Status:** Approved

### 192. Nix builds and updates the desktop app

- **Choice:** You get the desktop app with Nix, as a package or with `nix run`. The file `nix/desktop-libraries.json` lists every library with its checksum. After a change to a library, `nix run .#desktop-libraries` writes it again.
- **Why:** Your computer runs NixOS. The same package works for everyone, and nobody can swap a library without a build that fails.
- **What changes:** GitHub builds the package for each push, and uses it with a mouse and keyboard on a virtual screen. This adds a job of a few minutes, which runs next to the others.
- **Limits:** It runs on x86-64 only, and has no update button. An update comes from `main`, not from a release.
- **Other option:** A Flatpak or an AppImage, which also work without Nix.
- **To change it later:** Easy
- **Status:** Approved

### 193. A small Java inside the desktop app

- **Choice:** The package has only the parts of Java that the app uses. They take 127 MB in place of 573 MB.
- **Why:** You download less.
- **Limits:** If a new library needs another part, add it to `nix/desktop.nix`.
- **Other option:** The whole Java kit.
- **To change it later:** Easy
- **Status:** Approved

### 194. The desktop app ends at once

- **Choice:** After it saves and syncs, the app ends without the last clean-up of its system libraries.
- **Why:** In a trial, the graphics library once waited there forever. The next start would have found that hidden copy, and shown no window.
- **Other option:** Wait for a newer graphics library.
- **To change it later:** Easy
- **Status:** Approved

### 195. Small Kotlin parts stay

- **Choice:** ReOrgz moves to Rust, screens included. Kotlin stays only where Android needs it: alarms with their ring screen, widgets, notifications, the camera, the folder picker, contacts and updates.
- **Why:** You want one language, more speed, a smaller app and fewer faults. Android offers these parts only to Java or Kotlin. They only pass things on, and Rust makes every decision.
- **Other option:** Keep the Kotlin screens, and move only the rest.
- **To change it later:** Hard
- **Status:** Approved

### 196. Tauri shows the screens, and Dioxus draws them

- **Choice:** Tauri gives the window and the Android app. The pages inside it are Rust code that uses the library Dioxus.
- **Why:** In the trial, you found Tauri the smoothest, and it looked the best. With Dioxus as the library, the screens stay in Rust and can use the org code directly.
- **Limits:** Both draw through the browser part of Android and Linux. Dioxus is young. For example, it adds a new style to the old one in place of replacing it.
- **Other option:** Dioxus without Tauri, which felt worse on the phone. Slint, where too much was missing. Pages in TypeScript, which are more mature but add a second language.
- **To change it later:** Hard
- **Status:** Approved

### 197. The phone gets the desktop's layout

- **Choice:** Both apps use the same screens. Only the room on the screen decides the layout. On a phone, the left bar and Thoughty slide over the page, and a button shows the open tabs.
- **Why:** One design means less to maintain and less to learn.
- **Other option:** Two designs, as before.
- **To change it later:** Hard
- **Status:** Approved

### 198. Each step of the move is a pull request of its own

- **Choice:** The code behind the screens moves first, one part at a time. Then come the screens: first on the desktop, then on the phone. You approve each merge. No other new features come in with the new screens.
- **Why:** Today's tests check each part while today's screens still run on top. Faults are easy to see. A fault on the desktop can't make you miss an alarm.
- **Other option:** Everything at once.
- **To change it later:** Easy
- **Status:** Approved

### 199. Git in the app is Rust code

- **Choice:** The app uses the library `git2` for its copy of the repository. The server keeps the normal `git` program.
- **Why:** A phone has no `git` program. This replaces a Java library and its SSH part.
- **What changes:** Nothing that you see. The app keeps its key, its copy of the repository and the servers that it trusts. In a test, the old and the new code took turns on one repository, and their results matched.
- **Other option:** `gitoxide`, which is all Rust but can't push yet.
- **To change it later:** Medium
- **Status:** Approved

### 200. Git connects with OpenSSL and libssh2

- **Choice:** `git2` makes each connection to a Git server, with OpenSSL for HTTPS and libssh2 for SSH. The phone app brings both along. On the desktop, Nix provides OpenSSL and updates it. We write no connection or crypto code of our own. `AGENTS.md` now has this as a rule.
- **Why:** You decided this. Experts write and check these libraries. Our own code for this would not be safe.
- **What changes:** The app gives OpenSSL the certificates that your device trusts, so one that you added yourself keeps working. It gives libssh2 the servers that it knows, and libssh2 refuses a server whose key changed.
- **Limits:** On the phone, OpenSSL makes the app larger, and only an update of ReOrgz brings its security fixes. If you remove a certificate from your device, restart the app. Very old versions saved only a hash of a server's key. libssh2 can't check that, so the app asks you to forget the server once.
- **Other option:** `reqwest` and `russh` with our own code between them and `git2`. You rejected this.
- **To change it later:** Medium
- **Status:** Approved

### 201. OpenSSL protects the connection to your mailbox

- **Choice:** `tokio-native-tls` gives the server's email connection to OpenSSL, which encrypts it and checks the certificate. The server trusts a mailbox's own certificate only if it gets that file. This replaces decision 127.
- **Why:** The old code accepted any certificate from the same machine. So another program there could pretend to be Proton Mail Bridge and get your password. It was also our own check, which your rule forbids.
- **What changes:** On NixOS, Bridge hands its certificate to the server each time it starts, so you do nothing. On another Linux, export it from Bridge once, set `certificateFile`, and switch Bridge from STARTTLS to SSL. `docs/SERVER.md` says how. Until then, the server can't read that account. If Bridge makes a new certificate, export it again.
- **Limits:** The mailbox must use encryption from the start. With STARTTLS, a connection starts without encryption, and no library we use does that step for us. So the server no longer offers it. Nearly every mail server has port 993 for this.
- **Other option:** `io-imap`, which makes the whole connection. It changes often, and the server's email code would need a rewrite. Its usual setup also checks a certificate that you give it with code of its own.
- **To change it later:** Easy. Only one file knows about it.
- **Status:** Approved

### 202. You give ReOrgz Syncthing's certificate

- **Choice:** Paste Syncthing's certificate once in its settings, as you can for WebDAV. OkHttp then checks the certificate and its name. This replaces decision 32.
- **Why:** The old code accepted any certificate from this device. So another app on your phone could pretend to be Syncthing and get its API key. It was also our own check, which your rule forbids.
- **What changes:** If you show Syncthing's status over https, it stops until you paste the certificate. Your files still sync, and changes that clash still merge. Syncthing makes a new certificate before the old one ends, and then you paste it again.
- **Limits:** On a phone, you must use the export in the Syncthing app to get the certificate. If you set a password for the export, you need an app that can open such a zip file.
- **Other option:** Accept the certificate that answers first and remember it, as for a Git server over SSH. It is easier for you, but ReOrgz would accept an unchecked certificate that one time, with a check of our own.
- **To change it later:** Easy
- **Status:** Approved

### 203. libcurl makes the web requests for sync

- **Choice:** WebDAV, calendar links and Syncthing's status ask their servers through `curl`, the Rust form of libcurl. It uses OpenSSL, as Git does. It signs in with a name and password by itself (basic or digest). We only give it settings.
- **Why:** One library covers all three, and we write no sign-in or connection code. libcurl is one of the most used libraries for this. Two OkHttp add-ons and 200 lines of Kotlin leave the apps.
- **What changes:** Nothing that you need to do. Saved settings and the sync history stay. If a WebDAV server moved to another address, ReOrgz now asks you for the new one before it saves anything there.
- **Limits:** The app brings its own copy of libcurl, so only an update of ReOrgz brings its security fixes. These requests and Git don't use a web proxy from your phone's Wi-Fi settings. The choice what to upload, download or merge stays in Kotlin until the settings and the notes move too.
- **Other option:** `reqwest`, as on the server. It has no digest sign-in, so we would need another library for that. It also uses other encryption code than Git, and the app would carry both.
- **To change it later:** Easy. Only one file knows about the library.
- **Status:** Approved

### 204. Tink locks the passwords on your phone

- **Choice:** Google's library Tink encrypts the passwords and keys that the phone app saves. The key stays in the phone's secure hardware, as before.
- **Why:** The encryption was Android's own, but a few lines of ours put its result together. Your rule forbids that.
- **What changes:** Nothing that you need to do. Tink uses the same key and the same form, so the app still reads the passwords that you saved.
- **Limits:** Tink makes the app a little larger.
- **Other option:** `androidx.security`, which Google no longer develops and which saves in another form.
- **To change it later:** Easy. Only one file knows about it.
- **Status:** Approved

### 205. Repairs after the security check

- **Choice:** You asked for a security check of the app and the server. These faults are repaired:
  - **Files from a harmful Git server:** A commit with a made-up file name could write a file outside your notes.
    The sync now stops and names the file. The repository that your own server keeps also refuses such a commit.
  - **Your keys:** Your Git token and your Syncthing key no longer go along if a server sends the app to another address.
  - **Email senders:** An email can ask for answers at another address. Thoughty took that address for the sender, so a
    stranger could look like one of your contacts. Now only the "From" line counts, and the card warns you if your reply goes elsewhere.
  - **Links:** In Thoughty's text and on cards, you see the address of a link beside its words.
  - **Calendar links:** They accept only `http` and `https`.
  - **Other apps on your phone:** They can no longer crash ReOrgz with a wrong day.
- **Why:** Each one let someone else reach more than they should.
- **What changes:** If your Git server moved and sends the app on, enter its new address once.
- **Limits:** The "From" line can be false too. Your email provider checks it, and Thoughty doesn't.
- **Other option:** Skip a file with a made-up name and sync the rest. You would never learn that someone tried it.
- **To change it later:** Easy.
- **Status:** Approved

### 206. The signing key is alone, and each tool is the one we checked

- **Choice:** You asked to protect the release process. GitHub now makes a release in three jobs: one finds the version, one builds the
  app, and one signs it. Only the last one has your signing key. It runs Android's signing tool and semantic-release, and nothing that the app is built from.
- **Each outside tool is fixed:** The GitHub actions are named by their exact commit. Gradle and every library have a checksum, and a build stops if
  one differs. The checksums are in `gradle/verification-metadata.xml`.
- **No saved libraries:** The jobs that build the released app don't use GitHub's shared cache, which other jobs can fill.
- **Why:** Before, every library and Gradle plugin ran beside your key. A harmful one could have signed a false update that your phone accepts.
- **Limits:** A harmful version that we take in ourselves still gets into the app, but it can't steal the key. The checksums show that a file
  didn't change since we first loaded it, not that it was good then. Someone who takes over your GitHub account can still make a release.
- **What changes:** A release takes some minutes longer. After you change a library, write the checksums again. `docs/RELEASES.md` shows how.
- **Other option:** Keep the key off GitHub and sign each release on your computer. That is the safest, but each release then needs you.
- **To change it later:** Easy.
- **Status:** Approved, as the plan that you agreed to. The checksums for libraries are an addition to it.
