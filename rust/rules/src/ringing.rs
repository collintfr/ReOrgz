//! What happens while alarms ring: stopping, snoozing, missed alarms and repeated notifications.

use itertools::Itertools;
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
    /// When the plan was last made.
    #[serde(default)]
    pub changed: Option<DateTime>,
    /// Rings that locked before the plan changed. They ring even if their notes changed or went away.
    #[serde(default)]
    pub locked: Vec<Ring>,
    /// Rings that the user got a notice about.
    #[serde(default)]
    pub told: Vec<Ring>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum AlarmEvent {
    /// Notes or settings changed. This is the new plan, for the rings after [`AlarmState::handled`],
    /// and the snoozed rings that still matter.
    Changed(Vec<Ring>, Vec<Later>),
    /// The user doesn't want this ring. The note says so a moment later.
    Skip(Ring),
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
    /// An alarm rings soon. The user can still skip it.
    Soon(Ring),
    RemoveSoon(Ring),
}

/// The same ring of the same note. Its settings can differ.
fn is_same(a: &Ring, b: &Ring) -> bool {
    a.at == b.at && a.key() == b.key()
}

fn later(now: DateTime, minutes: i32) -> DateTime {
    now.plus_minutes(i64::from(minutes)).unwrap_or(now)
}

impl AlarmState {
    pub fn new(handled: DateTime) -> AlarmState {
        AlarmState {
            handled,
            planned: Vec::new(),
            snoozed: Vec::new(),
            nagging: Vec::new(),
            ringing: None,
            waiting: Vec::new(),
            quiet_used: false,
            changed: None,
            locked: Vec::new(),
            told: Vec::new(),
        }
    }

    pub fn step(mut self, event: AlarmEvent, now: DateTime, nag_minutes: i32, ways: &WaysOut) -> (AlarmState, Vec<AlarmEffect>) {
        match event {
            AlarmEvent::Changed(plan, snoozed) => {
                let locked = self.locked_rings(now);
                let plan = keep_locked(plan, &locked, &self.planned);
                // Stop repeating a notification for a task that is done or gone.
                let lives = |l: &Later| plan.iter().any(|r| r.key() == l.ring.key() || r.entry_ref == l.ring.entry_ref);
                let (live, gone): (Vec<_>, Vec<_>) = self.nagging.into_iter().partition(lives);
                let mut effects: Vec<AlarmEffect> = gone.iter().map(|l| AlarmEffect::Remove(l.ring.key())).collect();
                let (state, more) = AlarmState { planned: plan, nagging: live, snoozed, locked, changed: Some(now), ..self }.fire(now, nag_minutes);
                effects.extend(more);
                (state, effects)
            }
            AlarmEvent::Skip(ring) => {
                if !self.is_locked(&ring, now) {
                    self.planned.retain(|r| !is_same(r, &ring));
                }
                self.fire(now, nag_minutes)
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

    /// The rings that the user can't get out of any more. A ring that was first planned after its
    /// lock began doesn't count, so the user can still fix a mistake in a new alarm.
    pub fn locked_rings(&self, now: DateTime) -> Vec<Ring> {
        let has_locked = |r: &&Ring| r.locks.is_some_and(|at| at <= now && self.changed.is_none_or(|changed| changed < at));
        let fresh = self.planned.iter().filter(has_locked).filter(|r| !self.locked.iter().any(|l| is_same(l, r)));
        self.locked.iter().chain(fresh).filter(|r| r.at > now).cloned().collect()
    }

    pub fn is_locked(&self, ring: &Ring, now: DateTime) -> bool {
        self.locked_rings(now).iter().any(|l| is_same(l, ring))
    }

    /// The next times to wake up: one for alarms, one for notifications.
    pub fn next_wake(&self) -> (Option<DateTime>, Option<DateTime>) {
        let planned = self.planned.iter().filter(|r| r.at > self.handled).map(|r| (r.at, r.style));
        let snoozed = self.snoozed.iter().map(|l| (l.at, l.ring.style));
        let nagging = self.nagging.iter().map(|l| (l.at, NotifyStyle::Nag));
        // A notice comes before the alarm, and goes away when the alarm locks.
        let notices = self.planned.iter().filter_map(|r| r.notice).filter(|at| *at > self.handled);
        let quiet = notices.chain(self.told.iter().filter_map(|r| r.locks)).map(|at| (at, NotifyStyle::Silent));
        let (alarms, others): (Vec<_>, Vec<_>) = planned.chain(snoozed).chain(nagging).chain(quiet).partition(|r| r.1 == NotifyStyle::Alarm);
        let first = |rings: Vec<(DateTime, NotifyStyle)>| rings.into_iter().map(|r| r.0).min();
        (first(alarms), first(others))
    }

    fn next(mut self) -> (AlarmState, Vec<AlarmEffect>) {
        self.ringing = first(&mut self.waiting);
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

        let can_skip = |r: &Ring| r.at > now && r.locks.is_none_or(|at| at > now) && self.planned.iter().any(|p| is_same(p, r));
        let (mut told, over): (Vec<Ring>, Vec<Ring>) = self.told.iter().cloned().partition(can_skip);
        effects.extend(over.into_iter().map(AlarmEffect::RemoveSoon));
        let soon = self.planned.iter().filter(|r| r.notice.is_some_and(|at| at > self.handled && at <= now));
        let soon: Vec<Ring> = soon.filter(|r| can_skip(r) && !told.iter().any(|t| is_same(t, r))).cloned().collect();
        effects.extend(soon.iter().cloned().map(AlarmEffect::Soon));
        told.extend(soon);

        let nags = || self.nagging.iter().filter(|l| l.at <= now).map(|l| &l.ring);
        // Of the rings that share a key, only the first counts.
        let shown = notes.iter().map(|d| d.0).chain(nags()).unique_by(|r| r.key());
        effects.extend(shown.map(|r| AlarmEffect::Notify(r.clone())));
        let at = later(now, nag_minutes.max(1));
        let repeated = notes.iter().map(|d| d.0).filter(|r| r.style == NotifyStyle::Nag).chain(nags());
        let again: Vec<Later> = repeated.unique_by(|r| r.key()).map(|r| Later { ring: r.clone(), at }).collect();

        let new = on_time.into_iter().map(|d| d.0).filter(|r| self.ringing.as_ref() != Some(r) && !self.waiting.contains(r));
        let mut queue: Vec<Ring> = self.waiting.iter().chain(new).cloned().collect();
        let start = if self.ringing.is_none() { first(&mut queue) } else { None };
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
            changed: self.changed,
            locked: self.locked.into_iter().filter(|r| r.at > now).collect(),
            told,
        };
        (state, effects)
    }
}

/// Puts the locked rings back in a new plan, as they were when they locked.
fn keep_locked(plan: Vec<Ring>, locked: &[Ring], old: &[Ring]) -> Vec<Ring> {
    let has = |rings: &[Ring], ring: &Ring| rings.iter().any(|r| is_same(r, ring));
    // A new name or place makes the same alarm look like a new one.
    let was_renamed = |r: &Ring| !has(old, r) && locked.iter().any(|l| l.at == r.at && r.style == l.style && !has(&plan, l));
    let others = plan.iter().filter(|r| !has(locked, r) && !was_renamed(r));
    others.chain(locked).cloned().sorted_by_key(|r| r.at).collect()
}

/// Takes out the first ring, if there is one.
fn first(rings: &mut Vec<Ring>) -> Option<Ring> {
    (!rings.is_empty()).then(|| rings.remove(0))
}
