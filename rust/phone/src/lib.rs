//! The library that the app loads. The code is in `orgzly`, `rules` and `client`. This crate only joins them.

client::uniffi_reexport_scaffolding!();
orgzly::uniffi_reexport_scaffolding!();
rules::uniffi_reexport_scaffolding!();
