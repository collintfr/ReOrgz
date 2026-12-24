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
