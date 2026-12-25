// Copied from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
//! Confirms an object once enough camera frames show it.

use std::collections::VecDeque;

/// How many confident frames, over how long, confirm an object.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Policy {
    pub min_confidence: f32,
    pub required_matches: usize,
    pub min_span_millis: i64,
    pub max_frame_gap_millis: i64,
    /// Confirmation needs `required_matches` confident frames among the last `window_frames`
    /// frames. If both are equal, those frames must follow each other.
    pub window_frames: usize,
}

pub const COCO: Policy = Policy { min_confidence: 0.60, required_matches: 3, min_span_millis: 150, max_frame_gap_millis: 500, window_frames: 3 };

/// Reading text is slower than finding objects, so 3 of the last 5 frames confirm a label. That
/// allows for a frame where the label was blurred or turned away.
pub const LABEL_TEXT: Policy = Policy { min_confidence: 0.5, required_matches: 3, min_span_millis: 300, max_frame_gap_millis: 1500, window_frames: 5 };

/// Takes each new frame once, with the time from the camera.
#[derive(Clone, Debug)]
pub struct Confirmation {
    policy: Policy,
    last_frame: Option<i64>,
    /// The times of the recent frames, `None` for frames that didn't match.
    window: VecDeque<Option<i64>>,
    completed: bool,
}

impl Confirmation {
    pub fn new(policy: Policy) -> Confirmation {
        Confirmation { policy, last_frame: None, window: VecDeque::new(), completed: false }
    }

    fn matches(&self) -> usize {
        self.window.iter().flatten().count()
    }

    pub fn progress(&self) -> f32 {
        (self.matches() as f32 / self.policy.required_matches as f32).min(1.0)
    }

    pub fn observe(&mut self, confidence: Option<f32>, at: i64) -> bool {
        if self.completed || self.last_frame.is_some_and(|last| at <= last) {
            return false;
        }
        if self.last_frame.is_some_and(|last| at - last > self.policy.max_frame_gap_millis) {
            self.reset();
        }
        self.last_frame = Some(at);
        let matched = confidence.is_some_and(|c| c.is_finite() && c >= self.policy.min_confidence);
        if !matched && self.policy.window_frames == self.policy.required_matches {
            // The frames must follow each other, so a miss starts over.
            self.window.clear();
            return false;
        }
        self.window.push_back(matched.then_some(at));
        // A run without misses keeps growing, so its span counts from its first frame.
        if self.policy.window_frames > self.policy.required_matches {
            while self.window.len() > self.policy.window_frames {
                self.window.pop_front();
            }
        }
        // A window may not start with a miss, which would only shorten the span that counts.
        while self.window.front() == Some(&None) {
            self.window.pop_front();
        }
        let first = self.window.front().copied().flatten();
        self.completed = matched && self.matches() >= self.policy.required_matches && first.is_some_and(|first| at - first >= self.policy.min_span_millis);
        self.completed
    }

    pub fn reset(&mut self) {
        *self = Confirmation::new(self.policy);
    }
}
