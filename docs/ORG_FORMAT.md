# How ReOrgz uses org files

Your org files are the real data. ReOrgz keeps no other copy of your notes. It adds only
tags and properties to standard org, so Emacs keeps them and ignores them.

## What ReOrgz never does

- It doesn't change a file when it opens and saves it. The bytes stay the same.
- It doesn't change other notes when you edit one.
- It doesn't remove org text that it doesn't understand.

## Tags that do something

| Tag | What it does |
|---|---|
| `:alarm:` | Rings an alarm. Only the note's own tag counts, not a tag on its parent. |
| `:notify:` | Reminds you with a normal notification |
| `:nag:` | Reminds you again until you act |
| `:silent:` | Reminds you with no sound |

An alarm rings at the due date. If there is none, it rings at the start date, and then at
the first active date in the text. A date with no time rings at 9:00. You can change this
in settings.

## Properties

| Property | What it holds | Examples |
|---|---|---|
| `REPEAT_UNTIL` | The last date of a repeat | `2027-06-30` |
| `ALARM_AT` | Which date rings | `deadline`, `scheduled`, `event`, `all` |
| `ALARM_LEAD` | How early to ring. You can give more than one. | `10min`, `1d 1h` |
| `ALARM_DISMISS` | How to stop the alarm | `none`, `code:Kitchen`, `object:toothbrush`, `item:Pills, Vitamins`, `slider`, `numbers`, `reason` |
| `ALARM_SOUND` | The sound | `gentle_guitar`, `kalimba`, `classic_alarm`, `alarm_clock`, `air_horn`, `rooster` |
| `ALARM_SNOOZE` | Minutes to snooze. 0 turns snooze off. | `10` |
| `ALARM_DAYS` | The only weekdays on which it rings | `mon tue wed thu fri` |
| `ALARM_SKIP` | The times of the rings that you skipped | `2027-01-12T07:00` |
| `ALARM_LOCK` | How long before the ring nothing can turn it off | `3h` |
| `ALARM_OFF` | The alarm is off for now and keeps its settings | `t` |

Codes and items stay on the phone. The file holds only their names.

    * TODO Take pills :alarm:
    SCHEDULED: <2026-12-24 Thu 08:00 .+1d>
    :PROPERTIES:
    :ALARM_DISMISS: item:Pills
    :REPEAT_UNTIL: 2027-01-31
    :END:

## Lines at the top of a notebook

| Line | What it holds | Examples |
|---|---|---|
| `#+REORGZ_COLOR:` | The notebook's color | `red`, `orange`, `yellow`, `lime`, `green`, `teal`, `blue`, `violet`, `pink`, `gray` |
| `#+REORGZ_ICON:` | The notebook's icon. If ReOrgz doesn't know the name, it shows a book. | `home`, `work`, `garden`, `pizza` |

ReOrgz adds them only when you pick a color or an icon.

## Calendar links

Each calendar link has a notebook of its own. This line at the top makes it one:

    #+REORGZ_CALENDAR: https://outlook.example/calendar.ics

ReOrgz writes all of its entries again when the calendar changes, so an edit there wouldn't last. The app and
Thoughty refuse such edits. You can still change the notebook's name, color and icon.

- An event is an entry with a date and no state. A class that meets often is one entry with many dates.
- The dates are in your phone's time zone. They run from the start of last month to 13 months ahead.
- `ID` and `LOCATION` are properties, and the description is the text.
- The same calendar always gives the same text, so nothing changes in Git until the calendar does.

**The link is a secret.** Anyone who has it can read the calendar. It is in your notes, so keep their Git
repository private. Thoughty's model never sees the link.

## Repeats

| Question in the app | Org text |
|---|---|
| The next date in the pattern that is still ahead | `++1w` |
| One step after the old date | `+1w` |
| Counted from the day you finish | `.+1w` |

ReOrgz moves dates the same way as Emacs. One month after January 31 is March 3.

**Emacs doesn't apply `REPEAT_UNTIL`.** If you finish the task in Emacs, it keeps
repeating. ReOrgz marks it done when you finish the last one there.

## Archive

Each notebook has its own archive file, as in Emacs. `home.org` uses `home.org_archive`.
ReOrgz follows `#+ARCHIVE:` and the `ARCHIVE` property. It adds the same `ARCHIVE_`
properties as Emacs, and it uses them to put a note back.

## Search

| Search | What it finds |
|---|---|
| `milk` | Notes with this word |
| `b.home` | Notes in this notebook |
| `t.work` | Notes with this tag, or with it on a parent |
| `i.todo` | Notes in this state |
| `it.todo`, `it.done` | Open or finished tasks |
| `s.today`, `d.7d` | Start or due dates up to this day |
| `p.a` | Priority |
| `o.d` | Sorted by due date |
| `.` before a term | The opposite, such as `.it.done` |
| `or` | Either side |
