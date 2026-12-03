//! GameVault game core: rules, AI and puzzle generation for every game.
//!
//! This crate is pure and deterministic. It does no I/O, uses no async and
//! contains no unsafe code, so the same logic runs inside every native app
//! (through `gv_ffi`) and on the multiplayer server, which uses it to check
//! every move.
#![forbid(unsafe_code)]

pub mod ai;
pub mod puzzle;
pub mod games;
pub mod rng;
pub mod rules;
pub mod session;

pub use rules::{Outcome, Rules, Seat};
pub use session::{Difficulty, PlayError, SeatKind, Session};
