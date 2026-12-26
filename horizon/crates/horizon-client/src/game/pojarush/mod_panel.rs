// game-module-cfg: feature = "mods"
//! Capability `ui`'s item panel of a WebAssembly mod (WIT `interface
//! browser`, docs/mods.md): its items and recipe page as the native panel's
//! (`native_panel.rs`), and the panel's events back in the runtime's types.
use super::{
    Game,
    native_hooks::{
        NativeRecipeLayout, NativeRecipeResult, NativeRecipeView, PanelEvent as BrowserEvent,
    },
    native_panel::{Owner, Shown},
    native_panel_recipes::RecipePage,
};
use mod_api::Stack as BrowserStack;
use horizon_mods as m;

/// A WebAssembly mod's panel, converted once per `set-items` or
/// `set-recipes`.
impl Game<'_> {
    pub(super) fn pr_panel_wasm_sync(&mut self) {
        let Some((index, version, items)) = self.pmods.mods.browser_items() else {
            self.panel.wasm = None;
            return;
        };
        let owner = Owner::Wasm(index);
        let wasm = self.panel.wasm.as_ref();
        if wasm.is_some_and(|s| s.owner == owner && s.version == version) {
            return;
        }
        let items = items.iter().filter_map(stack).collect();
        let recipes = self.pmods.mods.browser_recipes(index).map(page);
        self.panel.wasm = Some(Shown {
            owner,
            version,
            items_version: version,
            recipes_version: version,
            items,
            recipes,
        });
    }
}

/// A runtime stack as the engine's: none for an item the registry doesn't know.
pub(super) fn stack(s: &m::BrowserStack) -> Option<BrowserStack> {
    Some(BrowserStack {
        item: mod_api::__private::item_key(&s.item)?,
        count: s.count,
        components: s.components.clone(),
    })
}
/// A native stack as the runtime's (`browser_key`).
pub(super) fn browser_stack(s: BrowserStack) -> m::BrowserStack {
    m::BrowserStack {
        item: mod_api::__private::item_key_id(s.item)
            .unwrap_or("minecraft:air")
            .to_owned(),
        count: s.count,
        components: s.components,
    }
}
fn layout(l: m::BrowserLayout) -> NativeRecipeLayout {
    match l {
        m::BrowserLayout::Grid => NativeRecipeLayout::Grid,
        m::BrowserLayout::Cooking => NativeRecipeLayout::Cooking,
        m::BrowserLayout::Single => NativeRecipeLayout::Single,
        m::BrowserLayout::Smithing => NativeRecipeLayout::Smithing,
        m::BrowserLayout::Brewing => NativeRecipeLayout::Brewing,
    }
}
fn stacks(list: &[m::BrowserStack]) -> Vec<BrowserStack> {
    list.iter().filter_map(stack).collect()
}
pub(super) fn page(p: &m::RecipePage) -> RecipePage {
    RecipePage {
        title: p.title.clone(),
        tabs: stacks(&p.tabs),
        tab: p.tab,
        recipes: p
            .recipes
            .iter()
            .map(|r| NativeRecipeView {
                layout: layout(r.layout),
                width: r.width,
                height: r.height,
                slots: r.slots.iter().map(|s| stacks(s)).collect(),
                results: r
                    .results
                    .iter()
                    .filter_map(stack)
                    .map(|s| NativeRecipeResult { stacks: vec![s], chance: None })
                    .collect(),
                fluid_inputs: Vec::new(),
                fluid_outputs: Vec::new(),
                extra_inputs: Vec::new(),
                extra_outputs: Vec::new(),
                note: r.note.clone(),
                action: r.action,
            })
            .collect(),
    }
}
pub(super) fn event(e: BrowserEvent) -> Option<m::BrowserEvent> {
    Some(match e {
        BrowserEvent::Clicked { index, right } => {
            m::BrowserEvent::Clicked(m::BrowserClick { index, right })
        }
        BrowserEvent::Search(text) => m::BrowserEvent::Search(text),
        // Not sent to WebAssembly mods: they hear their own keys
        // (`browser_key`).
        BrowserEvent::Key { key, stack } => m::BrowserEvent::Key(m::BrowserItemKey {
            key,
            stack: browser_stack(stack),
        }),
        BrowserEvent::SlotClicked {
            recipe,
            slot,
            stack,
            right,
        } => m::BrowserEvent::SlotClicked(m::BrowserSlotClick {
            recipe,
            slot,
            // An empty slot is the mods' `minecraft:air`.
            stack: stack.map_or_else(
                || m::BrowserStack { item: "minecraft:air".to_owned(), count: 0, components: String::new() },
                browser_stack,
            ),
            right,
        }),
        BrowserEvent::Action(i) => m::BrowserEvent::Action(i),
        BrowserEvent::Page(i) => m::BrowserEvent::Page(i),
        BrowserEvent::Back => m::BrowserEvent::Back,
        BrowserEvent::Tab(i) => m::BrowserEvent::Tab(i),
        _ => return None,
    })
}
