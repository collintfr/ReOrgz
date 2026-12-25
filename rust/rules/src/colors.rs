//! The colors that mean something in ReOrgz. They stay the same whatever colors the phone uses, so
//! they stand out from the phone's own colors.

/// One color for a dark screen and one for a light screen, as 0xRRGGBB.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Shade {
    pub dark: i32,
    pub light: i32,
}

impl Shade {
    const fn new(dark: i32, light: i32) -> Shade {
        Shade { dark, light }
    }
}

#[cfg_attr(feature = "phone", uniffi::export)]
impl Shade {
    pub fn on(&self, is_dark: bool) -> i32 {
        if is_dark { self.dark } else { self.light }
    }
}

pub const TODO: Shade = Shade::new(0xF87171, 0xB91C1C);
pub const OTHER_STATE: Shade = Shade::new(0x60A5FA, 0x1D4ED8);
pub const DONE: Shade = Shade::new(0x4ADE80, 0x15753A);
pub const LATE: Shade = TODO;
pub const THOUGHTY: Shade = Shade::new(0xA78BFA, 0x6D28D9);
/// Thoughty's color if the phone itself uses violet.
pub const THOUGHTY_SPARE: Shade = Shade::new(0x2DD4BF, 0x0C665F);
pub const FRESH: Shade = Shade::new(0xFACC15, 0x7A5200);
/// Behind the whole "Late" group, and behind each note in it.
pub const LATE_BACK: Shade = Shade::new(0x3A1717, 0xFFDAD6);
pub const LATE_ROW: Shade = Shade::new(0x4A2020, 0xFFEDEA);
/// Behind a note that slides away, and the words on top.
pub const DELETE: i32 = 0xC62828;
pub const ON_DELETE: i32 = 0xFFFFFF;
pub const ARCHIVE: i32 = 0xFACC15;
pub const ON_ARCHIVE: i32 = 0x241A00;
/// Behind a selected note, and behind the notes under it, which move along.
pub const SELECTED: Shade = Shade::new(0x333333, 0xE4E4E4);
pub const ALONGSIDE: Shade = Shade::new(0x1D1D1D, 0xF2F2F2);

/// The colors that a notebook can have. The names go into the org file.
pub const NOTEBOOKS: [(&str, Shade); 10] = [
    ("red", Shade::new(0xF87171, 0xB91C1C)),
    ("orange", Shade::new(0xFB923C, 0xB93C0A)),
    ("yellow", Shade::new(0xFACC15, 0x7A5200)),
    ("lime", Shade::new(0xA3E635, 0x47700B)),
    ("green", Shade::new(0x4ADE80, 0x15753A)),
    ("teal", Shade::new(0x2DD4BF, 0x0C665F)),
    ("blue", Shade::new(0x60A5FA, 0x1D4ED8)),
    ("violet", Shade::new(0xA78BFA, 0x6D28D9)),
    ("pink", Shade::new(0xF472B6, 0xBE185D)),
    ("gray", Shade::new(0xA3A3A3, 0x525252)),
];

pub fn thoughty_beside(phone: i32) -> Shade {
    if hue(phone).is_some_and(|h| (h - 262).abs() < 32) { THOUGHTY_SPARE } else { THOUGHTY }
}

/// From 0 to 360, or `None` for a gray.
pub fn hue(color: i32) -> Option<i32> {
    let [r, g, b] = parts(color);
    let top = r.max(g).max(b);
    let spread = top - r.min(g).min(b);
    if spread < 0.06 {
        return None;
    }
    let sixth = if top == r {
        ((g - b) / spread + 6.0) % 6.0
    } else if top == g {
        (b - r) / spread + 2.0
    } else {
        (r - g) / spread + 4.0
    };
    Some((sixth * 60.0) as i32)
}

/// How well one color shows on another, from 1 to 21. Text needs 4.5.
pub fn contrast(a: i32, b: i32) -> f64 {
    let light = |c: i32| {
        let [r, g, b] = parts(c).map(|p| if p <= 0.03928 { p / 12.92 } else { ((p + 0.055) / 1.055).powf(2.4) });
        0.2126 * r + 0.7152 * g + 0.0722 * b
    };
    let (a, b) = (light(a), light(b));
    (a.max(b) + 0.05) / (a.min(b) + 0.05)
}

fn parts(c: i32) -> [f64; 3] {
    [c >> 16 & 255, c >> 8 & 255, c & 255].map(|p| f64::from(p) / 255.0)
}
