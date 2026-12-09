//! Direct Rex client with optional native Ghostty terminal state; no Rex subprocesses.
pub mod control;
// Both clients use the same terminal data stream with their own control connection.
#[path = "../../src/data.rs"]
pub mod data;
#[cfg(feature = "ghostty")]
pub mod ghostty;
pub mod snapshot;
pub mod transport;
