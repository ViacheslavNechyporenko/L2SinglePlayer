use serde_json::json;

use super::start_tests::{inspector, project, FakeWindows, Scene};
use crate::outside::{Outside, Windows};
use crate::video_card::{choose, Build, Card, Weak, ENOUGH};

pub const NVIDIA: u32 = 0x10DE;
pub const AMD: u32 = 0x1002;
const INTEL: u32 = 0x8086;
const GIB: u64 = 1 << 30;

pub fn card(name: &str, vendor: u32, memory: u64) -> Card {
    Card { name: name.to_string(), vendor, memory }
}

/// The card, the build and the reason of a choice.
fn chosen(cards: &[Card]) -> (Option<String>, Build, Option<Weak>) {
    let choice = choose(Some(cards));
    (choice.card.map(|card| card.name), choice.build, choice.weak)
}

#[test]
fn the_build_by_the_card() {
    let of = |vendor, memory| {
        let (name, build, weak) = chosen(&[card("one", vendor, memory)]);
        assert_eq!(name.as_deref(), Some("one"), "a weak card is named too");
        (build, weak)
    };
    assert_eq!(ENOUGH, 3_758_096_384);
    for (vendor, build) in [(NVIDIA, Build::Cuda), (AMD, Build::Vulkan), (INTEL, Build::Vulkan)] {
        // To the byte.
        assert_eq!(of(vendor, ENOUGH), (build, None));
        assert_eq!(of(vendor, 16 * GIB), (build, None));
        assert_eq!(of(vendor, ENOUGH - 1), (Build::Cpu, Some(Weak::Memory)));
        // A card built into the processor.
        assert_eq!(of(vendor, 0), (Build::Cpu, Some(Weak::Memory)));
    }
    assert_eq!(chosen(&[]), (None, Build::Cpu, Some(Weak::NoCard)));
    let unknown = choose(None);
    assert_eq!((unknown.card, unknown.build, unknown.weak), (None, Build::Cpu, Some(Weak::Unknown)));
}

/// A laptop has two of them, and Windows may name the weak one first.
#[test]
fn the_card_with_the_most_memory() {
    let small = card("small", INTEL, GIB / 8);
    let nvidia = card("GeForce", NVIDIA, 4 * GIB);
    let amd = card("Radeon", AMD, 8 * GIB);
    assert_eq!(chosen(&[small.clone(), nvidia.clone()]), (Some("GeForce".into()), Build::Cuda, None));
    assert_eq!(chosen(&[nvidia.clone(), small]), (Some("GeForce".into()), Build::Cuda, None));
    assert_eq!(chosen(&[nvidia.clone(), amd.clone()]), (Some("Radeon".into()), Build::Vulkan, None));
    assert_eq!(chosen(&[amd, nvidia]), (Some("Radeon".into()), Build::Vulkan, None));
    // Two alike: the first of them, Windows puts the main one there.
    let alike = [card("first", NVIDIA, 8 * GIB), card("second", AMD, 8 * GIB)];
    assert_eq!(chosen(&alike), (Some("first".into()), Build::Cuda, None));
}

#[test]
fn the_words_for_the_page() {
    let word = |weak| serde_json::to_value(weak).unwrap();
    assert_eq!([Weak::NoCard, Weak::Memory, Weak::Unknown].map(word), [json!("noCard"), json!("memory"), json!("unknown")]);
    let word = |build| serde_json::to_value(build).unwrap();
    assert_eq!([Build::Cuda, Build::Vulkan, Build::Cpu].map(word), [json!("cuda"), json!("vulkan"), json!("cpu")]);
}

/// A check comes every few seconds, and the cards do not change.
#[test]
fn windows_is_asked_once() {
    let temp = project();
    let windows = FakeWindows::new(Scene::Nothing);
    let inspector = inspector(&temp, &windows);
    for _ in 0..3 {
        inspector.inspect();
    }
    assert_eq!(windows.times_cards_asked(), 1);
}

/// Only looks at this computer, whatever cards it has.
#[test]
fn a_real_look_at_the_cards() {
    let cards = Windows.video_cards();
    println!("{cards:?} -> {:?}", choose(cards.as_deref()));
    // No program drawn by Windows itself among them.
    assert!(cards.into_iter().flatten().all(|card| !card.name.is_empty() && !card.name.contains("Basic Render")));
}
