//! What happens while alarms ring: stopping, snoozing, missed alarms and repeated notifications.

use orgzly::DateTime;
use orgzly::text::eq_ignore_case;
use serde::{Deserialize, Serialize};

use crate::alarms::{NotifyStyle, Ring, StopMethod};

/// An alarm that comes later than this is a missed alarm, not one to ring.
pub const LATEST_RING_MINUTES: i64 = 60;
pub const QUIET_SECONDS: i32 = 30;

/// What you did to stop an alarm.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Proof {
    Pressed,
    Scanned(String),
    Seen(String),
    SeenItems(Vec<String>),
    SliderMatched,
    NumbersTapped,
    ReasonWritten,
}

/// The ways to stop an alarm if you can't scan.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct WaysOut {
    pub slider: bool,
    pub slider_matches: i32,
    pub numbers: bool,
    pub reason: bool,
    pub reason_words: i32,
}

impl Default for WaysOut {
    fn default() -> Self {
        WaysOut { slider: true, slider_matches: 10, numbers: true, reason: true, reason_words: 150 }
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl WaysOut {
    /// The ways to offer. An alarm always has a way out, so turning all of them off counts as all on.
    pub fn offered(&self) -> Vec<StopMethod> {
        let none = !(self.slider || self.numbers || self.reason);
        [(self.slider, StopMethod::Slider), (self.numbers, StopMethod::Numbers), (self.reason, StopMethod::WrittenReason)]
            .into_iter()
            .filter(|w| w.0 || none)
            .map(|w| w.1)
            .collect()
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl StopMethod {
    pub fn uses_camera(&self) -> bool {
        matches!(self, StopMethod::Code { .. } | StopMethod::Thing { .. } | StopMethod::Items { .. })
    }

    pub fn accepts(&self, proof: &Proof, ways: &WaysOut) -> bool {
        let fits = match (self, proof) {
            (StopMethod::Button, Proof::Pressed)
            | (StopMethod::Slider, Proof::SliderMatched)
            | (StopMethod::Numbers, Proof::NumbersTapped)
            | (StopMethod::WrittenReason, Proof::ReasonWritten) => true,
            (StopMethod::Code { name }, Proof::Scanned(code)) => eq_ignore_case(code, name),
            (StopMethod::Thing { category: id }, Proof::Seen(thing)) => thing == id,
            (StopMethod::Items { names }, Proof::SeenItems(seen)) => names.iter().all(|n| seen.iter().any(|s| s.to_lowercase() == n.to_lowercase())),
            _ => false,
        };
        fits || self.uses_camera() && ways.offered().iter().any(|w| w.accepts(proof, ways))
    }

    /// False if this phone doesn't have the code or item. Then only the ways out stop the alarm.
    pub fn is_on_phone(&self, codes: &[String], items: &[String]) -> bool {
        match self {
            StopMethod::Code { name } => codes.iter().any(|c| eq_ignore_case(c, name)),
            StopMethod::Items { names } => names.iter().all(|n| items.iter().any(|i| eq_ignore_case(i, n))),
            _ => true,
        }
    }
}

/// Move a slider to a target, again and again. `left` is how many matches are still to come.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct SliderTask {
    pub target: i32,
    pub left: i32,
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl SliderTask {
    pub fn is_done(&self) -> bool {
        self.left <= 0
    }

    pub fn release(&self, value: i32, next_target: i32) -> SliderTask {
        if value != self.target || self.is_done() { *self } else { SliderTask { target: next_target, left: self.left - 1 } }
    }
}

/// Tap the numbers 1 to 25 in order. `order` is where each number is on the grid.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct NumbersTask {
    pub order: Vec<i32>,
    pub next: i32,
}

impl NumbersTask {
    pub fn new(order: Vec<i32>) -> NumbersTask {
        NumbersTask { order, next: 1 }
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl NumbersTask {
    pub fn is_done(&self) -> bool {
        self.next as usize > self.order.len()
    }

    pub fn tap(&self, number: i32) -> NumbersTask {
        NumbersTask { next: self.next + i32::from(number == self.next), order: self.order.clone() }
    }
}

/// A ring that comes again at `at`.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Later {
    pub ring: Ring,
    pub at: DateTime,
}

/// Everything the app needs to ring, even before the phone unlocks.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct AlarmState {
    /// The app has handled every ring up to this time.
    pub handled: DateTime,
    #[serde(default)]
    pub planned: Vec<Ring>,
    #[serde(default)]
    pub snoozed: Vec<Later>,
    #[serde(default)]
    pub nagging: Vec<Later>,
    #[serde(default)]
    pub ringing: Option<Ring>,
    #[serde(default)]
    pub waiting: Vec<Ring>,
    #[serde(default)]
    pub quiet_used: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum AlarmEvent {
    /// Notes or settings changed. This is the new plan, for the rings after [`AlarmState::handled`].
    Changed(Vec<Ring>),
    Tick,
    Snooze,
    Stop(Proof),
    /// The user needs quiet for a moment to scan something. Each ring allows this once.
    AskQuiet,
    /// The user acted on a notification or removed it.
    Seen(String),
    SnoozeNotification(String, i32),
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum AlarmEffect {
    StartRinging(Ring),
    StopRinging,
    GoQuiet(i32),
    Notify(Ring),
    ShowMissed(Ring),
    Remove(String),
}

fn later(now: DateTime, minutes: i32) -> DateTime {
    now.plus_minutes(i64::from(minutes)).unwrap_or(now)
}

impl AlarmState {
    pub fn new(handled: DateTime) -> AlarmState {
        AlarmState { handled, planned: Vec::new(), snoozed: Vec::new(), nagging: Vec::new(), ringing: None, waiting: Vec::new(), quiet_used: false }
    }

    pub fn step(mut self, event: AlarmEvent, now: DateTime, nag_minutes: i32, ways: &WaysOut) -> (AlarmState, Vec<AlarmEffect>) {
        match event {
            AlarmEvent::Changed(plan) => {
                // Stop repeating a notification for a task that is done or gone.
                let lives = |l: &Later| plan.iter().any(|r| r.key() == l.ring.key() || r.entry_ref == l.ring.entry_ref);
                let (live, gone): (Vec<_>, Vec<_>) = self.nagging.into_iter().partition(lives);
                let mut effects: Vec<AlarmEffect> = gone.iter().map(|l| AlarmEffect::Remove(l.ring.key())).collect();
                let (state, more) = AlarmState { planned: plan, nagging: live, ..self }.fire(now, nag_minutes);
                effects.extend(more);
                (state, effects)
            }
            AlarmEvent::Tick => self.fire(now, nag_minutes),
            AlarmEvent::Snooze => match self.ringing.clone().filter(|r| r.snooze_minutes > 0) {
                Some(ring) => {
                    let at = later(now, ring.snooze_minutes);
                    self.snoozed.push(Later { ring, at });
                    self.next()
                }
                None => (self, Vec::new()),
            },
            AlarmEvent::Stop(proof) => {
                if self.ringing.as_ref().is_some_and(|r| r.stop.accepts(&proof, ways)) {
                    self.next()
                } else {
                    (self, Vec::new())
                }
            }
            AlarmEvent::AskQuiet => {
                if self.ringing.is_none() || self.quiet_used {
                    (self, Vec::new())
                } else {
                    (AlarmState { quiet_used: true, ..self }, vec![AlarmEffect::GoQuiet(QUIET_SECONDS)])
                }
            }
            AlarmEvent::Seen(key) => {
                self.nagging.retain(|l| l.ring.key() != key);
                (self, vec![AlarmEffect::Remove(key)])
            }
            AlarmEvent::SnoozeNotification(key, minutes) => {
                let ring = self.nagging.iter().map(|l| &l.ring).chain(&self.planned).find(|r| r.key() == key).cloned();
                self.nagging.retain(|l| l.ring.key() != key);
                self.snoozed.extend(ring.map(|ring| Later { ring, at: later(now, minutes) }));
                (self, vec![AlarmEffect::Remove(key)])
            }
        }
    }

    /// The next times to wake up: one for alarms, one for notifications.
    pub fn next_wake(&self) -> (Option<DateTime>, Option<DateTime>) {
        let planned = self.planned.iter().filter(|r| r.at > self.handled).map(|r| (r.at, r.style));
        let snoozed = self.snoozed.iter().map(|l| (l.at, l.ring.style));
        let nagging = self.nagging.iter().map(|l| (l.at, NotifyStyle::Nag));
        let (alarms, others): (Vec<_>, Vec<_>) = planned.chain(snoozed).chain(nagging).partition(|r| r.1 == NotifyStyle::Alarm);
        let first = |rings: Vec<(DateTime, NotifyStyle)>| rings.into_iter().map(|r| r.0).min();
        (first(alarms), first(others))
    }

    fn next(mut self) -> (AlarmState, Vec<AlarmEffect>) {
        self.ringing = if self.waiting.is_empty() { None } else { Some(self.waiting.remove(0)) };
        self.quiet_used = false;
        let start = self.ringing.clone().map(AlarmEffect::StartRinging);
        (self, [Some(AlarmEffect::StopRinging), start].into_iter().flatten().collect())
    }

    fn fire(self, now: DateTime, nag_minutes: i32) -> (AlarmState, Vec<AlarmEffect>) {
        let fresh = self.planned.iter().filter(|r| r.at > self.handled && r.at <= now).map(|r| (r, r.at));
        let woken = self.snoozed.iter().filter(|l| l.at <= now).map(|l| (&l.ring, l.at));
        let (alarms, notes): (Vec<_>, Vec<_>) = fresh.chain(woken).partition(|d| d.0.style == NotifyStyle::Alarm);
        let (on_time, missed): (Vec<_>, Vec<_>) = alarms.into_iter().partition(|d| d.1.plus_minutes(LATEST_RING_MINUTES).is_none_or(|end| end >= now));
        let mut effects: Vec<AlarmEffect> = missed.into_iter().map(|d| AlarmEffect::ShowMissed(d.0.clone())).collect();

        let nags = || self.nagging.iter().filter(|l| l.at <= now).map(|l| &l.ring);
        let shown = distinct(notes.iter().map(|d| d.0).chain(nags()));
        effects.extend(shown.into_iter().map(|r| AlarmEffect::Notify(r.clone())));
        let at = later(now, nag_minutes.max(1));
        let again: Vec<Later> = distinct(notes.iter().map(|d| d.0).filter(|r| r.style == NotifyStyle::Nag).chain(nags()))
            .into_iter()
            .map(|r| Later { ring: r.clone(), at })
            .collect();

        let new = on_time.into_iter().map(|d| d.0).filter(|r| self.ringing.as_ref() != Some(r) && !self.waiting.contains(r));
        let mut queue: Vec<Ring> = self.waiting.iter().chain(new).cloned().collect();
        let start = if self.ringing.is_none() && !queue.is_empty() { Some(queue.remove(0)) } else { None };
        effects.extend(start.clone().map(AlarmEffect::StartRinging));

        let kept = self.nagging.iter().filter(|l| l.at > now && !again.iter().any(|a| a.ring.key() == l.ring.key())).cloned();
        let nagging = kept.chain(again.iter().cloned()).collect();
        let state = AlarmState {
            handled: self.handled.max(now),
            nagging,
            quiet_used: start.is_none() && self.quiet_used,
            ringing: self.ringing.or(start),
            waiting: queue,
            planned: self.planned.into_iter().filter(|r| r.at > now).collect(),
            snoozed: self.snoozed.into_iter().filter(|l| l.at > now).collect(),
        };
        (state, effects)
    }
}

/// Keeps the first ring for each key.
fn distinct<'a>(rings: impl Iterator<Item = &'a Ring>) -> Vec<&'a Ring> {
    let mut keys = Vec::new();
    rings
        .filter(|r| {
            let key = r.key();
            let is_new = !keys.contains(&key);
            if is_new {
                keys.push(key);
            }
            is_new
        })
        .collect()
}
