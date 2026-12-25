//! The library that the app loads. The code is in `orgzly` and `rules`. This crate only joins them.

orgzly::uniffi_reexport_scaffolding!();
rules::uniffi_reexport_scaffolding!();
