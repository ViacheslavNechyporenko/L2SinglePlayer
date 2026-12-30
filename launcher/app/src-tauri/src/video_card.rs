// The video card of this computer and the build of the engine of the bot AI model it calls for (ADR-2009). Step 08 of the setup gets the
// build ready made (setup_plan.rs); run from the wizard, it chooses by the same rule itself.

use serde::Serialize;
use windows::Win32::Graphics::Dxgi::{CreateDXGIFactory1, IDXGIFactory1, DXGI_ADAPTER_FLAG_SOFTWARE, DXGI_ERROR_NOT_FOUND};

/// Bytes: the model fits into a card with this much. 3.5 GiB: a card sold as "4 GB" shows a little less.
pub const ENOUGH: u64 = 3_758_096_384;
const NVIDIA: u32 = 0x10DE;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Card {
    pub name: String,
    /// The PCI number of its maker.
    pub vendor: u32,
    /// Bytes of its own memory: what it takes from the computer is not counted.
    pub memory: u64,
}

/// Of the engine, as step 08 calls them.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Build {
    Cuda,
    Vulkan,
    Cpu,
}

/// Why the model goes to the processor.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub enum Weak {
    NoCard,
    /// Its own memory is not enough.
    Memory,
    /// Windows did not tell of the cards.
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Choice {
    /// The one with the most memory of its own.
    pub card: Option<Card>,
    pub build: Build,
    pub weak: Option<Weak>,
}

/// None - Windows did not tell.
pub fn choose(cards: Option<&[Card]>) -> Choice {
    let weak = |card: Option<&Card>, why| Choice { card: card.cloned(), build: Build::Cpu, weak: Some(why) };
    let Some(cards) = cards else {
        return weak(None, Weak::Unknown);
    };
    // Of equals - the first: Windows names the one with the desktop first.
    let Some(card) = cards.iter().rev().max_by_key(|card| card.memory) else {
        return weak(None, Weak::NoCard);
    };
    if card.memory < ENOUGH {
        return weak(Some(card), Weak::Memory);
    }
    let build = if card.vendor == NVIDIA { Build::Cuda } else { Build::Vulkan };
    Choice { card: Some(card.clone()), build, weak: None }
}

/// The cards of this computer without those that Windows only draws by itself.
pub fn list() -> windows::core::Result<Vec<Card>> {
    // SAFETY: no arguments; what comes back counts its owners itself.
    let factory: IDXGIFactory1 = unsafe { CreateDXGIFactory1() }?;
    let mut cards = Vec::new();
    for index in 0.. {
        // SAFETY: the factory lives as long as this function.
        let adapter = match unsafe { factory.EnumAdapters1(index) } {
            Ok(adapter) => adapter,
            Err(error) if error.code() == DXGI_ERROR_NOT_FOUND => break,
            Err(error) => return Err(error),
        };
        // SAFETY: the adapter is the one just given.
        let told = unsafe { adapter.GetDesc1() }?;
        if told.Flags & DXGI_ADAPTER_FLAG_SOFTWARE.0 as u32 != 0 {
            continue;
        }
        let end = told.Description.iter().position(|unit| *unit == 0).unwrap_or(told.Description.len());
        let name = String::from_utf16_lossy(&told.Description[..end]).trim().to_string();
        cards.push(Card { name, vendor: told.VendorId, memory: told.DedicatedVideoMemory as u64 });
    }
    Ok(cards)
}
