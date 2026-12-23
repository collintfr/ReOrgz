# Decisions

These are the choices I made while building ReOrgz. The plan left them open, or the work
showed that they matter. **You review each one before anything goes into `main`.**

Change "To review" to "Approved", or write what you want instead.

## The ones that affect you most

### 1. Every note change by Thoughty needs a card

- **Choice:** Thoughty can read, search, ask and send reminders freely. It can't write to a notebook without your approval. If a note changes first, its card expires.
- **Why:** You asked for approval of every change.
- **Other option:** Trusting small changes, such as tags.
- **To change it later:** Easy
- **Status:** To review

### 2. Limits on Thoughty

- **Choice:** At most 5 reminders a day, none from 22:00 to 8:00, 16 steps for each request, and about 60,000 characters of chat sent each time. You can change the reminder limits in the app.
- **Why:** You wanted direct reminders, but a confused model shouldn't flood you or run forever.
- **Other option:** No limits.
- **To change it later:** Easy
- **Status:** To review

### 3. Reviews are off until you turn them on

- **Choice:** You choose the number of days, the hour and the instructions.
- **Why:** A review sends your notes to the model with nobody watching.
- **Other option:** A daily review from the start.
- **To change it later:** Easy
- **Status:** To review

### 4. Voice notes go to the inbox first

- **Choice:** ReOrgz saves your words, then Thoughty suggests notes. The first copy stays in your inbox until you delete it.
- **Why:** You lose nothing if the model fails.
- **Other option:** Saving only what Thoughty suggests.
- **To change it later:** Easy
- **Status:** To review

### 5. Only a note's own `:alarm:` tag rings

- **Choice:** A note doesn't ring because its parent has the tag.
- **Why:** One tag on a heading could set off many alarms.
- **Other option:** Passing the tag down, as org does with other tags.
- **To change it later:** Easy
- **Status:** To review

### 6. An alarm rings for the next date even if the last one isn't done

- **Choice:** A repeating alarm keeps ringing on each new date.
- **Why:** A wake-up alarm must ring tomorrow even if you forget to mark today done.
- **Other option:** Waiting until you finish the task.
- **To change it later:** Medium
- **Status:** To review

### 7. The way out of a code or item alarm

- **Choice:** If you can't scan, you write a reason of 200 to 250 words. QRAlarm works the same way. Snooze is still there unless you turn it off for that alarm.
- **Why:** You need a way out, but it must take effort.
- **Other option:** A long wait, or no way out.
- **To change it later:** Easy
- **Status:** To review

### 8. Alarm volume and sound

- **Choice:** ReOrgz raises a very low alarm volume to half and puts it back later. The sound grows over 20 seconds. Scanning makes it quiet for 20 seconds, once for each ring.
- **Why:** You must hear an alarm, and scanning is hard with a loud sound.
- **Other option:** Always using your volume.
- **To change it later:** Easy
- **Status:** To review

### 9. Late alarms

- **Choice:** If the phone was off and an alarm is more than 60 minutes late, you get a "Missed alarm" notification. It doesn't ring.
- **Why:** An old alarm at a random time is no help.
- **Other option:** Always ringing.
- **To change it later:** Easy
- **Status:** To review

### 10. Sync stops before it deletes many files

- **Choice:** If sync wants to delete at least 3 files and at least half of them, it waits for your approval.
- **Why:** An empty server or folder is usually a mistake.
- **Other option:** Always following the server.
- **To change it later:** Easy
- **Status:** To review

### 11. When sync tells you about problems

- **Choice:** The wait grows from 30 seconds to 6 hours. You hear about a sign-in or setup problem at once, and about other problems after 12 hours. Being offline doesn't count as a failure.
- **Why:** You get too many WebDAV notifications today.
- **Other option:** A notification after a set number of failures.
- **To change it later:** Easy
- **Status:** To review

### 12. ReOrgz needs access to all files

- **Choice:** The app reads one folder that you choose.
- **Why:** Syncthing, Git and ReOrgz can then use the same files directly.
- **Other option:** Android's folder picker. It's slower, and Git can't use it.
- **To change it later:** Hard
- **Status:** To review

### 13. Colors

- **Choice:** The app follows your phone's colors and its light or dark setting. Dark mode is pure black. If you turn off the phone's colors, you get black and green.
- **Why:** It matches your home screen.
- **Other option:** Always black and green.
- **To change it later:** Easy
- **Status:** To review

## Org files

### 14. A new org library

- **Choice:** ReOrgz has its own parser. It keeps each byte that you don't change.
- **Why:** Orgzly's library changes spacing when it saves.
- **Other option:** Orgzly's `org-java`.
- **To change it later:** Hard
- **Status:** To review

### 15. Your files are the only copy

- **Choice:** ReOrgz keeps notes in memory and has no database.
- **Why:** Nothing can get out of step. A few thousand notes load quickly.
- **Other option:** A database as an index, as the plan said.
- **To change it later:** Medium
- **Status:** To review

### 16. Dates move as in Emacs

- **Choice:** One month after January 31 is March 3.
- **Why:** The same file gives the same result in both apps.
- **Other option:** The last day of the month.
- **To change it later:** Easy
- **Status:** To review

### 17. New repeats use `++`

- **Choice:** If you finish late, the next date is the next one in the pattern that is still ahead. You can pick another rule.
- **Why:** It suits bills and weekly tasks best.
- **Other option:** `+`, which can give a date in the past.
- **To change it later:** Easy
- **Status:** To review

### 18. The end of a repeat

- **Choice:** The `REPEAT_UNTIL` property holds the last date. ReOrgz marks the task done after the last one. A date already in the file always counts, even if it's after the end.
- **Why:** Org has no end date, and a property doesn't break other apps.
- **Other option:** A special date format.
- **To change it later:** Medium
- **Status:** To review

### 19. Emacs doesn't know about the end date

- **Choice:** If you finish a task in Emacs, it keeps repeating until you finish it in ReOrgz.
- **Why:** Only a change to your Emacs setup could fix this.
- **Other option:** Giving you an Emacs script. I can write one if you want it.
- **To change it later:** Easy
- **Status:** To review

### 20. Done tasks get a closed date

- **Choice:** ReOrgz adds `CLOSED`. For repeats, it sets `LAST_REPEAT` and adds a line to `LOGBOOK`.
- **Why:** Emacs does the same with common settings.
- **Other option:** No record.
- **To change it later:** Easy
- **Status:** To review

### 21. An extra property, `ALARM_DAYS`

- **Choice:** It limits an alarm to some weekdays. The plan didn't have it.
- **Why:** "Weekdays only" is a common need, and org can't repeat that way.
- **Other option:** Five separate alarms.
- **To change it later:** Easy
- **Status:** To review

### 22. Day names in dates are in English

- **Choice:** `<2026-12-24 Thu>` stays the same in any phone language.
- **Why:** Emacs and other apps expect it.
- **Other option:** Your phone's language.
- **To change it later:** Easy
- **Status:** To review

### 23. Old text encodings stay

- **Choice:** A file that isn't UTF-8 stays as it is.
- **Why:** Changing it could damage text.
- **Other option:** Converting to UTF-8.
- **To change it later:** Easy
- **Status:** To review

### 24. Undo goes back 50 steps

- **Choice:** Undo merges, so it keeps newer changes from sync. It resets when the app closes.
- **Why:** It's enough for mistakes.
- **Other option:** Saving undo steps in a file.
- **To change it later:** Easy
- **Status:** To review

## Sync

### 25. One folder, several ways to sync

- **Choice:** You can use Syncthing, WebDAV and Git together, for the same folder.
- **Why:** It's simple, and the merge rules are the same for all.
- **Other option:** A sync setting for each notebook, as in Orgzly.
- **To change it later:** Hard
- **Status:** To review

### 26. Merges go note by note

- **Choice:** ReOrgz asks you only when both sides change the same part of the same note. For a closed date, it keeps the later one.
- **Why:** Most changes don't really clash.
- **Other option:** Merging line by line.
- **To change it later:** Hard
- **Status:** To review

### 27. Syncthing conflict files

- **Choice:** ReOrgz merges each conflict file and then deletes it. If it can't tell which side deleted something, it keeps both.
- **Why:** Syncthing doesn't keep the version that both started from.
- **Other option:** Leaving the files for you.
- **To change it later:** Medium
- **Status:** To review

### 28. Where Git keeps its data

- **Choice:** In the app's private storage, not in your notebooks folder.
- **Why:** Syncthing must not copy a Git folder. It causes damage.
- **Other option:** A `.git` folder next to your notes.
- **To change it later:** Medium
- **Status:** To review

### 29. Other files in Git

- **Choice:** If a file that isn't org changes on both sides, ReOrgz keeps both. The server's copy gets "(from server)" in its name.
- **Why:** It can't merge pictures.
- **Other option:** Asking you.
- **To change it later:** Easy
- **Status:** To review

### 30. The first SSH connection

- **Choice:** ReOrgz trusts a server the first time and remembers it. If its identity changes, sync stops and tells you.
- **Why:** Most SSH apps work this way.
- **Other option:** Showing you the fingerprint first.
- **To change it later:** Easy
- **Status:** To review

### 31. Home servers

- **Choice:** ReOrgz allows addresses with no encryption (`http://`) and certificates that you add to the phone.
- **Why:** Home servers and local models often need them. Use them only on a network you trust.
- **Other option:** Only secure addresses.
- **To change it later:** Easy
- **Status:** To review

### 32. Syncthing's certificate

- **Choice:** ReOrgz accepts Syncthing's own certificate only when Syncthing runs on this phone.
- **Why:** Syncthing makes its own certificate, which Android doesn't trust. The connection never leaves the phone.
- **Other option:** Asking you to install the certificate.
- **To change it later:** Easy
- **Status:** To review

### 33. No copies of passwords or settings in Google backups

- **Choice:** Passwords and keys are encrypted on the phone and stay there.
- **Why:** A backup could leak them. You set up sync again on a new phone.
- **Other option:** Android's backup.
- **To change it later:** Easy
- **Status:** To review

## How it's built

### 34. Android 12 to 16

- **Choice:** The app needs Android 12 and is made for Android 16.
- **Why:** You chose Android 12 or later.
- **Other option:** Newer rules, which would add work with no gain.
- **To change it later:** Easy
- **Status:** To review

### 35. Fewer libraries

- **Choice:** The app has no Room, Hilt or media3. It uses Android's own player.
- **Why:** The code is shorter and builds faster.
- **Other option:** The same set as QRAlarm.
- **To change it later:** Medium
- **Status:** To review

### 36. Alarms work before the first unlock

- **Choice:** The phone keeps the next 3 rings for each alarm in storage that opens before you unlock it. It holds the titles of those notes.
- **Why:** An alarm must ring after an overnight restart.
- **Other option:** Ringing only after you unlock.
- **To change it later:** Medium
- **Status:** To review

### 37. The app file is about 107 MB

- **Choice:** Most of it is code to recognize objects and labels, sounds, and libraries that I didn't shrink.
- **Why:** Shrinking can break Git and the camera code in ways that only a phone shows.
- **Other option:** Shrinking the code later.
- **To change it later:** Easy
- **Status:** To review

### 38. The app's own signing key

- **Choice:** I made a key and sent it only to you. It isn't in Git.
- **Why:** Updates install over the old app only with the same key.
- **Other option:** A key in GitHub's secrets. You can add it later.
- **To change it later:** Easy
- **Status:** To review

### 39. Not included

- **Choice:** Clock tables, habit graphs, running code, LaTeX, Dropbox and your phone's calendar. ReOrgz keeps org text that uses them.
- **Why:** The plan left them out.
- **Other option:** Adding them later.
- **To change it later:** Easy
- **Status:** To review
