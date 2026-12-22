//! Pojarush's Mod Menu, the game's Mods screen: every mod with its icon, name and description on
//! the left, and the chosen one's page on the right, with its settings button, facts and links.
//! The two sides scroll apart. A search box, a sort and a filter sit above them. There is no
//! switch on it: which mods run is the launcher's choice.
//! [`ModsScreen::draw`] gives the screen's GUI calls; the options screens host it as
//! `Page::Mods`.
use crate::{
    font::Patch,
    hud::HudAtlas,
    mod_list::ModList,
    pack_screen,
    screen_draw::{self as d, Draw, Measure, TextField},
    text::{Style, Text},
};
use horizon_hooks::mod_links::{self, Links};
use std::{cell::Cell, collections::HashMap, sync::Arc};

/// The room above and below the two sides.
const HEADER_H: i32 = 32;
const FOOTER_H: i32 = 33;
const CONTROL_H: i32 = 20;
/// The screen's margin, and what a side keeps free on its right for the scrollbar.
const MARGIN: i32 = 6;
const RIGHT_PAD: i32 = 14;
/// A list row: its icon with 2 px around it, and 2 px to the next row.
const ICON: i32 = 32;
const ROW_H: i32 = ICON + 4;
const ROW_STEP: i32 = ROW_H + 2;
const LINE_H: i32 = 10;
const SCROLLBAR_W: i32 = 6;
const WHEEL_STEP: f64 = 19.0;
const ROWS: usize = 1000;
const RED: u32 = 0xFF5555;
const GOLD: u32 = 0xFFAA00;
const DIM: u32 = 0x808080;

/// What a click on the screen asks the game to do.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Action {
    None,
    /// The Open Mods Folder button.
    OpenFolder,
    /// The Done button.
    Back,
    /// The gear: the settings page of the mod at this index of `ModList::installed`.
    Config(usize),
    /// Website, Issues or the license: this link, through a confirmation.
    Link(String),
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Sort {
    /// In the order the mods were loaded.
    #[default]
    Installed,
    AToZ,
    ZToA,
}
impl Sort {
    fn next(self) -> Self {
        match self {
            Self::Installed => Self::AToZ,
            Self::AToZ => Self::ZToA,
            Self::ZToA => Self::Installed,
        }
    }
    fn key(self) -> &'static str {
        match self {
            Self::Installed => "horizon.modmenu.sort.installed",
            Self::AToZ => "horizon.modmenu.sort.az",
            Self::ZToA => "horizon.modmenu.sort.za",
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Filter {
    #[default]
    All,
    WithSettings,
    On,
    Off,
}
impl Filter {
    fn next(self) -> Self {
        match self {
            Self::All => Self::WithSettings,
            Self::WithSettings => Self::On,
            Self::On => Self::Off,
            Self::Off => Self::All,
        }
    }
    fn key(self) -> &'static str {
        match self {
            Self::All => "horizon.modmenu.filter.all",
            Self::WithSettings => "horizon.modmenu.filter.settings",
            Self::On => "horizon.modmenu.filter.on",
            Self::Off => "horizon.modmenu.filter.off",
        }
    }
    fn keeps(self, e: &Entry) -> bool {
        match self {
            Self::All => true,
            Self::WithSettings => e.config,
            Self::On => e.on,
            Self::Off => !e.on,
        }
    }
}

/// One mod as the screen shows it.
#[derive(Clone, Debug, Default)]
struct Entry {
    id: String,
    name: String,
    version: String,
    minecraft: String,
    authors: String,
    credits: String,
    license: String,
    license_url: Option<String>,
    homepage: Option<String>,
    issues: Option<String>,
    description: String,
    /// The texture its icon is drawn from: a key of [`ModsScreen::icons`].
    icon: Option<String>,
    /// Its place in `ModList::installed`; none for Horizon itself.
    index: Option<usize>,
    /// It has a settings page for the gear to open.
    config: bool,
    on: bool,
    /// Why it is not running, or that it is not on.
    status: Option<Text>,
    /// What loading it warned of.
    notes: Vec<Text>,
}
impl Entry {
    /// The game the mods run in, last in the list, with the people who made it.
    fn horizon(links: &[&Links]) -> Self {
        let links = links.iter().find(|links| links.id == "horizon");
        let link = |of: fn(&Links) -> Option<&'static str>| links.and_then(|l| of(l)).map(str::to_owned);
        Self {
            id: "horizon".into(),
            name: "Horizon".into(),
            version: horizon_core::release::VERSION.into(),
            minecraft: horizon_core::VANILLA_VERSION.into(),
            authors: "Ludovic Marie and the Horizon contributors".into(),
            license: "LGPL-3.0-or-later".into(),
            license_url: link(|l| l.license),
            homepage: link(|l| l.homepage),
            issues: link(|l| l.issues),
            description: crate::lang::get("horizon.mods.screen.horizon.description"),
            on: true,
            ..Self::default()
        }
    }
}

/// A scroll position and the scrollbar press that holds it (`AbstractScrollArea`).
#[derive(Clone, Debug, Default)]
struct Scroll {
    amount: f64,
    /// The pointer's last y while the scrollbar is held.
    held: Option<f64>,
}
impl Scroll {
    fn max(content: i32, view: i32) -> i32 {
        (content - view).max(0)
    }
    fn set(&mut self, value: f64, content: i32, view: i32) {
        self.amount = value.clamp(0.0, f64::from(Self::max(content, view)));
    }
    /// The scroller's height.
    fn bar(content: i32, view: i32) -> i32 {
        let bar = ((view * view) as f32 / content.max(1) as f32) as i32;
        bar.clamp(32, (view - 8).max(32)).min(view.max(0))
    }
    /// `AbstractScrollArea.mouseDragged` while the scrollbar is held.
    fn drag(&mut self, y: f64, top: i32, content: i32, view: i32) {
        let Some(last) = self.held else { return };
        if y < f64::from(top) {
            self.set(0.0, content, view);
        } else if y > f64::from(top + view) {
            self.set(f64::from(Self::max(content, view)), content, view);
        } else {
            let max = f64::from(Self::max(content, view).max(1));
            let room = f64::from((view - Self::bar(content, view)).max(1));
            self.set(
                self.amount + (y - last) * (max / room).max(1.0),
                content,
                view,
            );
        }
        self.held = Some(y);
    }
    /// The scrollbar's sprites, when there is anything to scroll.
    fn draw(&self, out: &mut Vec<Draw>, x: i32, top: i32, content: i32, view: i32) {
        let max = Self::max(content, view);
        if max == 0 {
            return;
        }
        let bar = Self::bar(content, view);
        let y = (self.amount as i32 * (view - bar) / max + top).max(top);
        d::sprite(out, "widget/scroller_background", x, top, SCROLLBAR_W, view);
        d::sprite(out, "widget/scroller", x, y, SCROLLBAR_W, bar);
    }
}

/// The rectangles of the screen, `[x, y, width, height]`.
struct Geo {
    search: [i32; 4],
    sort: [i32; 4],
    filter: [i32; 4],
    /// The rows' column, its scrollbar right of it.
    list: [i32; 4],
    /// The chosen mod's page, its scrollbar right of it.
    panel: [i32; 4],
    /// Open Mods Folder and Done.
    footer: [[i32; 4]; 2],
}

fn hit(r: [i32; 4], x: f64, y: f64) -> bool {
    x >= f64::from(r[0])
        && y >= f64::from(r[1])
        && x < f64::from(r[0] + r[2])
        && y < f64::from(r[1] + r[3])
}
/// A side with its scrollbar.
fn with_bar(r: [i32; 4]) -> [i32; 4] {
    [r[0], r[1], r[2] + RIGHT_PAD, r[3]]
}

/// A piece of the chosen mod's page, placed from the page's top left.
struct Placed {
    at: [i32; 4],
    kind: Kind,
    /// What pressing it does.
    action: Action,
}
enum Kind {
    Image(String),
    Line(Text),
    Button(Text),
    /// The button of the mod's settings page.
    Settings,
}

fn tr(key: &str) -> Text {
    Text::translate(key, &[])
}

/// The Mods screen and its state.
#[derive(Clone, Debug)]
pub struct ModsScreen {
    pub width: i32,
    pub height: i32,
    in_world: bool,
    entries: Vec<Entry>,
    /// The mods' icons by [`Entry::icon`], 128x128 RGBA, for [`Self::bind_icons`].
    pub icons: HashMap<String, Arc<[u8]>>,
    search: TextField,
    sort: Sort,
    filter: Filter,
    /// Indices into `entries` that the search and the filter keep, in the order shown.
    shown: Vec<usize>,
    selected: Option<usize>,
    list: Scroll,
    panel: Scroll,
    /// The page's height as last drawn, for scrolling.
    panel_content: Cell<i32>,
}

impl ModsScreen {
    /// The installed mods, then Horizon.
    pub fn new(width: i32, height: i32, in_world: bool, mods: &ModList) -> Self {
        let mut icons = HashMap::new();
        let mut entries = Vec::new();
        for (index, installed) in mods.installed.iter().enumerate() {
            let info = mods.info.get(&installed.id).cloned().unwrap_or_default();
            let key = format!("mod/{index}/icon");
            let png = info.icon.as_deref().and_then(pack_screen::load_icon);
            let icon = png.map(|png| {
                icons.insert(key.clone(), png);
                key
            });
            let on = mods.is_on(index);
            let status = match &installed.problem {
                Some(problem) => Some(Text::literal(problem.clone()).with_color(RED)),
                None if !on => Some(tr("horizon.mods.screen.off").with_color(d::GRAY)),
                None => None,
            };
            let notes = info
                .warnings
                .iter()
                .map(|(key, args)| {
                    let args: Vec<_> = args.iter().map(|a| Text::literal(a.clone())).collect();
                    Text::translate(key, &args).with_color(GOLD)
                })
                .collect();
            entries.push(Entry {
                id: installed.id.clone(),
                name: if info.name.is_empty() {
                    installed.title.clone()
                } else {
                    info.name
                },
                version: info.version,
                minecraft: info.minecraft,
                authors: info.authors.join(", "),
                credits: info.credits,
                license: info.license,
                license_url: info.license_url,
                homepage: info.homepage,
                issues: info.issues,
                description: installed.description.clone(),
                icon,
                index: Some(index),
                config: installed
                    .native
                    .as_ref()
                    .is_some_and(|page| !page.settings.is_empty() || !page.mappings.is_empty())
                    || mods.pojarush_config.contains(&installed.id),
                on,
                status,
                notes,
            });
        }
        entries.push(Entry::horizon(mod_links::engine::all()));
        let mut search = TextField::new(0, 0, 0, CONTROL_H);
        search.max_length = 64;
        search.hint = Some(tr("horizon.mods.screen.search").with_color(d::GRAY));
        let mut screen = Self {
            width,
            height,
            in_world,
            entries,
            icons,
            search,
            sort: Sort::default(),
            filter: Filter::default(),
            shown: Vec::new(),
            selected: None,
            list: Scroll::default(),
            panel: Scroll::default(),
            panel_content: Cell::new(0),
        };
        screen.place();
        screen.refresh();
        screen
    }

    fn geo(&self) -> Geo {
        let half = self.width / 2;
        let view = (self.height - HEADER_H - FOOTER_H).max(0);
        let right = half + MARGIN;
        let side_w = (half - MARGIN - RIGHT_PAD).max(0);
        let control_w = ((self.width - right - MARGIN - 4) / 2).max(0);
        let footer_w = ((self.width - 4) / 2).clamp(1, 150);
        let footer_x = self.width / 2 - footer_w - 2;
        Geo {
            search: [MARGIN, 6, side_w, CONTROL_H],
            sort: [right, 6, control_w, CONTROL_H],
            filter: [right + control_w + 4, 6, control_w, CONTROL_H],
            list: [MARGIN, HEADER_H, side_w, view],
            panel: [right, HEADER_H, (self.width - right - RIGHT_PAD).max(0), view],
            footer: [0, 1].map(|i| {
                [footer_x + i * (footer_w + 4), self.height - 27, footer_w, CONTROL_H]
            }),
        }
    }
    /// Puts the search box where the layout has it.
    fn place(&mut self) {
        let [x, y, w, h] = self.geo().search;
        (self.search.x, self.search.y) = (x, y);
        (self.search.width, self.search.height) = (w, h);
    }
    pub fn resize(&mut self, width: i32, height: i32) {
        (self.width, self.height) = (width, height);
        self.place();
        self.clamp_scrolls();
    }
    fn list_content(&self) -> i32 {
        self.shown.len() as i32 * ROW_STEP + 2
    }
    fn clamp_scrolls(&mut self) {
        let g = self.geo();
        let (list, panel) = (self.list_content(), self.panel_content.get());
        self.list.set(self.list.amount, list, g.list[3]);
        self.panel.set(self.panel.amount, panel, g.panel[3]);
    }
    /// The mods the search and the filter keep, in the sort's order. The chosen one stays while it
    /// is among them, else the first is chosen.
    fn refresh(&mut self) {
        let query = self.search.value.to_lowercase();
        let matches = |e: &Entry| {
            [&e.name, &e.id, &e.description].iter().any(|t| t.to_lowercase().contains(&query))
        };
        let mut shown: Vec<usize> = (0..self.entries.len())
            .filter(|&i| self.filter.keeps(&self.entries[i]) && matches(&self.entries[i]))
            .collect();
        if self.sort != Sort::Installed {
            shown.sort_by_key(|&i| self.entries[i].name.to_lowercase());
        }
        if self.sort == Sort::ZToA {
            shown.reverse();
        }
        if !self.selected.is_some_and(|s| shown.contains(&s)) {
            self.selected = shown.first().copied();
            self.panel.amount = 0.0;
        }
        self.shown = shown;
        self.clamp_scrolls();
    }
    fn select(&mut self, entry: usize) {
        if self.selected != Some(entry) {
            self.panel.amount = 0.0;
        }
        self.selected = Some(entry);
    }
    fn current(&self) -> Option<&Entry> {
        self.entries.get(self.selected?)
    }
    /// The name of the mod whose page is beside the list.
    pub fn shown_mod(&self) -> Option<&str> {
        self.current().map(|e| e.name.as_str())
    }
    /// The mod whose row is under a point of the list scrolled by `amount`, as its place in
    /// `shown`.
    fn row_at(&self, g: &Geo, x: f64, y: f64, amount: f64) -> Option<usize> {
        if !hit(g.list, x, y) {
            return None;
        }
        let below = y - f64::from(g.list[1] + 2) + amount;
        let row = (below >= 0.0).then(|| (below / f64::from(ROW_STEP)) as usize)?;
        (row < self.shown.len()).then_some(row)
    }
    /// `AbstractSelectionList.setFocused`: the controller's or the keyboard's focus is on the row
    /// at this point of the list drawn scrolled by `amount`, so that mod is selected and the
    /// search box lets go of the typing. Whether a row was there.
    pub fn focus_row(&mut self, x: f64, y: f64, amount: f64) -> bool {
        let Some(row) = self.row_at(&self.geo(), x, y, amount) else {
            return false;
        };
        self.search.focused = false;
        self.select(self.shown[row]);
        true
    }
    /// Where the right stick's wheel lands while a controller's hidden pointer is at `at`, on the
    /// focused widget: over the list or the page it stays, and anywhere else it is the middle of
    /// the one on its side.
    pub fn stick_scroll_point(&self, at: (f32, f32)) -> (f32, f32) {
        let g = self.geo();
        let (x, y) = (f64::from(at.0), f64::from(at.1));
        if hit(g.list, x, y) || hit(g.panel, x, y) {
            return at;
        }
        let [ax, ay, aw, ah] = if at.0 < g.panel[0] as f32 {
            g.list
        } else {
            g.panel
        };
        ((ax + aw / 2) as f32, (ay + ah / 2) as f32)
    }
    /// The up and down keys: the previous or next mod in the list.
    pub fn step(&mut self, delta: i32) {
        let Some(last) = self.shown.len().checked_sub(1) else {
            return;
        };
        let at = self
            .selected
            .and_then(|s| self.shown.iter().position(|&i| i == s))
            .unwrap_or(0);
        let next = (at as i32 + delta).clamp(0, last as i32);
        self.select(self.shown[next as usize]);
        let view = self.geo().list[3];
        let content = self.list_content();
        let (top, bottom) = (next * ROW_STEP, (next + 1) * ROW_STEP + 2);
        let amount = self.list.amount;
        if f64::from(top) < amount {
            self.list.set(f64::from(top), content, view);
        } else if f64::from(bottom) > amount + f64::from(view) {
            self.list.set(f64::from(bottom - view), content, view);
        }
    }

    pub fn search_focused(&self) -> bool {
        self.search.focused
    }
    /// Typed text, when the search box has the focus.
    pub fn type_text(&mut self, m: &Measure, s: &str) {
        if self.search.focused && self.search.insert_text(m, s) {
            self.refresh();
        }
    }
    /// Backspace in the search box.
    pub fn erase(&mut self, m: &Measure, count: isize) {
        if self.search.focused && self.search.delete_chars(m, -count) {
            self.refresh();
        }
    }
    /// Ctrl+A/C/V/X in the search box; false when it does not have the focus.
    pub fn shortcut(
        &mut self,
        m: &Measure,
        shortcut: crate::clipboard::EditShortcut,
        clipboard: &mut dyn crate::clipboard::Clipboard,
    ) -> bool {
        if !self.search.focused {
            return false;
        }
        if self.search.shortcut(m, shortcut, clipboard) {
            self.refresh();
        }
        true
    }

    /// The page of `e` in a column `width` wide, and its height: the icon beside the name, what
    /// the mod does, then the facts about it and its links.
    fn page(&self, m: &Measure, e: &Entry, width: i32) -> (Vec<Placed>, i32) {
        let mut out = Vec::new();
        let mut y = 4;
        let gear = match e.index {
            Some(index) if e.config => Action::Config(index),
            _ => Action::None,
        };
        let has_gear = gear != Action::None;
        let mut name_x = 0;
        if let Some(icon) = &e.icon {
            out.push(Placed {
                at: [0, y, ICON, ICON],
                kind: Kind::Image(icon.clone()),
                action: gear.clone(),
            });
            name_x = ICON + 6;
        }
        let lines = |text: &Text, width: i32| d::label_lines(m, text, width.max(1), ROWS, &Style::default());
        let name_w = width - name_x - if has_gear { CONTROL_H + 4 } else { 0 };
        let mut name_y = y + 1;
        for (line, _) in lines(&Text::literal(e.name.clone()), name_w).into_iter().take(3) {
            out.push(Placed {
                at: [name_x, name_y, name_w, 9],
                kind: Kind::Line(line),
                action: Action::None,
            });
            name_y += LINE_H;
        }
        if has_gear {
            out.push(Placed {
                at: [width - CONTROL_H, y, CONTROL_H, CONTROL_H],
                kind: Kind::Settings,
                action: gear,
            });
            name_y = name_y.max(y + CONTROL_H);
        }
        y = name_y.max(y + if name_x > 0 { ICON + 2 } else { 0 }) + 4;
        let mut paragraph = |text: Text, action: Action| {
            for (line, w) in lines(&text, width) {
                out.push(Placed {
                    at: [0, y, w, 9],
                    kind: Kind::Line(line),
                    action: action.clone(),
                });
                y += LINE_H;
            }
            y += 4;
        };
        if let Some(status) = &e.status {
            paragraph(status.clone(), Action::None);
        }
        if !e.description.is_empty() {
            paragraph(Text::literal(e.description.clone()), Action::None);
        }
        for note in &e.notes {
            paragraph(note.clone(), Action::None);
        }
        let gray = |label: &str, value: &str| Text::literal(format!("{label}: {value}")).with_color(d::GRAY);
        let label = |key: &str| tr(key).plain();
        let license = match (&e.license_url, e.license.is_empty()) {
            (Some(url), _) => Action::Link(url.clone()),
            _ => Action::None,
        };
        for (name, value, action) in [
            (label("horizon.modmenu.version"), &e.version, Action::None),
            ("Minecraft".to_owned(), &e.minecraft, Action::None),
            (label("horizon.modmenu.license"), &e.license, license),
            (label("horizon.modmenu.by"), &e.authors, Action::None),
            (label("horizon.modmenu.credits"), &e.credits, Action::None),
        ] {
            if !value.is_empty() {
                paragraph(gray(&name, value), action);
            }
        }
        let links = [
            ("horizon.modmenu.website", &e.homepage),
            ("horizon.modmenu.issues", &e.issues),
        ];
        let links: Vec<_> = links
            .into_iter()
            .filter_map(|(key, url)| url.clone().map(|url| (key, url)))
            .collect();
        let button_w = (width - 4) / 2;
        for (i, (key, url)) in links.iter().enumerate() {
            out.push(Placed {
                at: [i as i32 * (button_w + 4), y, button_w, CONTROL_H],
                kind: Kind::Button(tr(key)),
                action: Action::Link(url.clone()),
            });
        }
        if !links.is_empty() {
            y += CONTROL_H + 4;
        }
        (out, y)
    }

    /// A left click: what it asks of the game, and whether it sounds as a button.
    pub fn click(&mut self, m: &Measure, x: f64, y: f64) -> (Action, bool) {
        self.place();
        let g = self.geo();
        if hit(g.search, x, y) {
            self.search.focused = true;
            self.search.click(m, x, false, false);
            return (Action::None, false);
        }
        self.search.focused = false;
        for (r, action) in g.footer.into_iter().zip([Action::OpenFolder, Action::Back]) {
            if hit(r, x, y) {
                return (action, true);
            }
        }
        if hit(g.sort, x, y) {
            self.sort = self.sort.next();
            self.refresh();
            return (Action::None, true);
        }
        if hit(g.filter, x, y) {
            self.filter = self.filter.next();
            self.refresh();
            return (Action::None, true);
        }
        if let Some(row) = self.row_at(&g, x, y, self.list.amount) {
            let entry = self.shown[row];
            self.select(entry);
            // A press on the icon opens the settings at once.
            let e = &self.entries[entry];
            if let (true, Some(index), true) = (e.config, e.index, x < f64::from(g.list[0] + ICON + 4)) {
                return (Action::Config(index), true);
            }
            return (Action::None, false);
        }
        if hit(with_bar(g.list), x, y) && Scroll::max(self.list_content(), g.list[3]) > 0 {
            self.list.held = Some(y);
            return (Action::None, false);
        }
        let Some(e) = self.current().cloned() else {
            return (Action::None, false);
        };
        let [px, py, pw, view] = g.panel;
        let (items, content) = self.page(m, &e, pw);
        self.panel_content.set(content);
        if hit(g.panel, x, y) {
            let (inside_x, inside_y) = (x - f64::from(px), y - f64::from(py) + self.panel.amount);
            let pressed = items
                .into_iter()
                .find(|i| i.action != Action::None && hit(i.at, inside_x, inside_y));
            return pressed.map_or((Action::None, false), |i| (i.action, true));
        }
        if hit(with_bar(g.panel), x, y) && Scroll::max(content, view) > 0 {
            self.panel.held = Some(y);
        }
        (Action::None, false)
    }
    /// The pointer moved with the button held: a held scrollbar follows it.
    pub fn drag(&mut self, y: f64) {
        let g = self.geo();
        let content = self.list_content();
        self.list.drag(y, g.list[1], content, g.list[3]);
        self.panel.drag(y, g.panel[1], self.panel_content.get(), g.panel[3]);
    }
    pub fn release(&mut self) {
        self.list.held = None;
        self.panel.held = None;
    }
    /// The mouse wheel over the list or the page.
    pub fn scroll(&mut self, x: f64, y: f64, amount: f64) {
        let g = self.geo();
        let by = amount * WHEEL_STEP;
        if hit(with_bar(g.list), x, y) {
            let content = self.list_content();
            self.list.set(self.list.amount - by, content, g.list[3]);
        } else if hit(with_bar(g.panel), x, y) {
            self.panel.set(self.panel.amount - by, self.panel_content.get(), g.panel[3]);
        }
    }

    /// Points the icon blits of `draws` at the atlas's icon slots and writes the icons into them.
    pub fn bind_icons(&self, draws: &mut [Draw], atlas: &HudAtlas, patches: &mut Vec<Patch>) {
        pack_screen::bind_icon_slots(&self.icons, draws, atlas, patches);
    }

    /// The screen's calls over the menu background. `blink_ms` is the time since the search box
    /// took the focus.
    pub fn draw(&self, m: &Measure, mouse: (i32, i32), blink_ms: u64, now_ms: i64) -> Vec<Draw> {
        let g = self.geo();
        let mut out = Vec::new();
        let prefix = if self.in_world { "inworld_" } else { "" };
        let view = g.list[3];
        d::blit(
            &mut out,
            &format!("textures/gui/{prefix}menu_list_background.png"),
            0,
            HEADER_H,
            (0.0, 0.0),
            self.width,
            view,
            [32, 32],
        );
        for (name, y) in [("header", HEADER_H - 2), ("footer", HEADER_H + view)] {
            let texture = format!("textures/gui/{prefix}{name}_separator.png");
            d::blit(&mut out, &texture, 0, y, (0.0, 0.0), self.width, 2, [32, 2]);
        }
        let hovered = self.search.contains(f64::from(mouse.0), f64::from(mouse.1));
        self.search.draw_hovered(&mut out, m, blink_ms, None, hovered);
        for (r, key) in [(g.sort, self.sort.key()), (g.filter, self.filter.key())] {
            control(&mut out, m, &tr(key), r, mouse, now_ms);
        }
        self.draw_list(&mut out, m, &g, mouse);
        self.draw_page(&mut out, m, &g, mouse, now_ms);
        let [folder, done] = g.footer;
        control(&mut out, m, &tr("horizon.mods.open_folder"), folder, mouse, now_ms);
        crate::widgets::declare_action(crate::widgets::Action::Back, done.map(|v| v as f32), true);
        control(&mut out, m, &tr("gui.done"), done, mouse, now_ms);
        out
    }

    /// The rows in view: the icon, the name and two lines of what the mod does.
    fn draw_list(&self, out: &mut Vec<Draw>, m: &Measure, g: &Geo, mouse: (i32, i32)) {
        let [x, y, w, h] = g.list;
        let amount = self.list.amount as i32;
        out.push(Draw::Scissor { x0: x, y0: y, x1: x + w, y1: y + h });
        for (position, &i) in self.shown.iter().enumerate() {
            let top = y + 2 - amount + position as i32 * ROW_STEP;
            if top + ROW_H < y || top > y + h {
                continue;
            }
            let e = &self.entries[i];
            // A row a controller's focus can land on, while its middle, where a press goes, is in
            // view; the control socket's widget tree names it.
            if (y..y + h).contains(&(top + ROW_H / 2)) {
                let rect = [x as f32, top as f32, w as f32, ROW_H as f32];
                crate::widgets::record_as(&e.name, rect, true, crate::widgets::Kind::Row);
                crate::widgets::target_as(rect, crate::widgets::Kind::Row);
            }
            if self.selected == Some(i) {
                d::fill(out, x, top, x + w, top + ROW_H, 0xFF80_8080u32 as i32);
                d::fill(out, x + 1, top + 1, x + w - 1, top + ROW_H - 1, 0xFF00_0000u32 as i32);
            }
            let (icon_x, icon_y) = (x + 2, top + 2);
            let mut text_x = x + 4;
            if let Some(icon) = &e.icon {
                d::blit(out, icon, icon_x, icon_y, (0.0, 0.0), ICON, ICON, [ICON, ICON]);
                text_x = x + ICON + 6;
            }
            let over = d::inside(mouse, icon_x, icon_y, ICON, ICON) && (y..y + h).contains(&mouse.1);
            if e.config && over {
                settings_overlay(out, [icon_x, icon_y, ICON, ICON]);
            }
            let room = x + w - text_x - 2;
            if room <= 0 {
                continue;
            }
            let name = Text::literal(e.name.clone());
            let name = if e.on { name } else { name.with_color(d::GRAY) };
            d::string_widget(out, m, &name, text_x, top + 4, room);
            let about = Text::colored(e.description.clone(), DIM);
            for (k, (line, _)) in d::label_lines(m, &about, room, 2, &Style::default()).into_iter().enumerate() {
                d::text(out, line, text_x, top + 15 + k as i32 * LINE_H, d::WHITE, true);
            }
        }
        out.push(Draw::NoScissor);
        let content = self.list_content();
        self.list.draw(out, x + w + 2, y, content, h);
        // A focus step off the rows in view scrolls the list before it leaves it.
        let max = Scroll::max(content, h);
        if max > 0 {
            let rect = [x as f32, y as f32, w as f32, h as f32];
            crate::widgets::scroll_area(rect, self.list.amount as f32, max as f32);
        }
    }

    /// The chosen mod's page.
    fn draw_page(&self, out: &mut Vec<Draw>, m: &Measure, g: &Geo, mouse: (i32, i32), now_ms: i64) {
        let Some(e) = self.current() else { return };
        let [px, py, pw, view] = g.panel;
        let (items, content) = self.page(m, e, pw);
        self.panel_content.set(content);
        let scroll = self.panel.amount.min(f64::from(Scroll::max(content, view))) as i32;
        // Outside the page's band the pointer is on nothing of it.
        let mouse = if (py..py + view).contains(&mouse.1) { mouse } else { (-1, -1) };
        out.push(Draw::Scissor { x0: px, y0: py, x1: px + pw, y1: py + view });
        for item in items {
            let [x, y, w, h] = item.at;
            let at = [px + x, py + y - scroll, w, h];
            if at[1] + h < py || at[1] > py + view {
                continue;
            }
            match item.kind {
                Kind::Image(icon) => {
                    d::blit(out, &icon, at[0], at[1], (0.0, 0.0), w, h, [w, h]);
                    if item.action != Action::None && d::inside(mouse, at[0], at[1], w, h) {
                        settings_overlay(out, at);
                    }
                }
                Kind::Line(line) => d::text(out, line, at[0], at[1], d::WHITE, true),
                Kind::Button(label) => control(out, m, &label, at, mouse, now_ms),
                Kind::Settings => {
                    let hover = d::inside(mouse, at[0], at[1], w, h);
                    crate::widgets::widget_cursor(hover, true);
                    let rect = at.map(|v| v as f32);
                    crate::widgets::record(&crate::lang::get("horizon.mods.screen.config"), rect, true);
                    d::button(out, m, &Text::empty(), at[0], at[1], w, h, true, hover, now_ms);
                    settings_bars(out, at);
                }
            }
        }
        out.push(Draw::NoScissor);
        self.panel.draw(out, px + pw + 2, py, content, view);
    }
}

/// A button of the screen, named for a controller's focus and the control socket.
fn control(out: &mut Vec<Draw>, m: &Measure, label: &Text, [x, y, w, h]: [i32; 4], mouse: (i32, i32), now_ms: i64) {
    let hover = d::inside(mouse, x, y, w, h);
    crate::widgets::widget_cursor(hover, true);
    crate::widgets::record(&label.plain(), [x as f32, y as f32, w as f32, h as f32], true);
    d::button(out, m, label, x, y, w, h, true, hover, now_ms);
}

/// Over an icon that opens its mod's settings: three bars on Pojarush's purple.
fn settings_overlay(out: &mut Vec<Draw>, [x, y, w, h]: [i32; 4]) {
    let (back, rim) = (0xBE2A_0B3Eu32 as i32, 0xFFB9_8CF2u32 as i32);
    d::fill(out, x, y, x + w, y + h, rim);
    d::fill(out, x + 1, y + 1, x + w - 1, y + h - 1, back);
    settings_bars(out, [x, y, w, h]);
}
fn settings_bars(out: &mut Vec<Draw>, [x, y, w, h]: [i32; 4]) {
    let bar = w / 2;
    for k in 0..3 {
        let top = y + h / 2 - 5 + k * 4;
        d::fill(out, x + (w - bar) / 2, top, x + (w + bar) / 2, top + 2, d::WHITE);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::mod_list::{Installed, ModInfo, NativePage, NativeSetting, NativeSettingValue};

    fn atlas() -> HudAtlas {
        HudAtlas::build(&horizon_assets::resource_source::ResourceSource::directory(
            std::path::PathBuf::from("/nonexistent/horizon-test-assets"),
        ))
        .unwrap()
    }
    /// Zoom with a settings page and a link, Actions, and Zebra, which is stopped.
    fn mods() -> ModList {
        let page = NativePage {
            settings: vec![NativeSetting {
                key: "open".into(),
                label: "Open".into(),
                tooltip: None,
                value: NativeSettingValue::Toggle(true),
                category: None,
                show_when: None,
            }],
            ..NativePage::default()
        };
        let mut mods = ModList::default();
        for (id, native, problem) in [
            ("zoom", Some(page), None),
            ("actions", None, None),
            ("zebra", None, Some("Not loaded: boom".to_owned())),
        ] {
            mods.installed.push(Installed {
                id: id.into(),
                title: format!("{id} 1.0"),
                description: format!("{id} does things. ").repeat(20),
                problem,
                dev: false,
                native,
            });
            mods.info.insert(
                id.into(),
                ModInfo {
                    name: id.into(),
                    version: "1.0".into(),
                    homepage: (id == "zoom").then(|| "https://example.org/zoom".into()),
                    ..ModInfo::default()
                },
            );
        }
        mods
    }
    fn names(screen: &ModsScreen) -> Vec<&str> {
        screen.shown.iter().map(|&i| screen.entries[i].name.as_str()).collect()
    }
    fn middle(r: [i32; 4]) -> (f64, f64) {
        (f64::from(r[0] + r[2] / 2), f64::from(r[1] + r[3] / 2))
    }
    fn press(screen: &mut ModsScreen, m: &Measure, r: [i32; 4]) -> Action {
        let (x, y) = middle(r);
        screen.click(m, x, y).0
    }

    #[test]
    fn the_sort_the_filter_and_the_search_choose_the_rows() {
        let atlas = atlas();
        let m = Measure(&atlas.font);
        let mut screen = ModsScreen::new(427, 240, false, &mods());
        assert_eq!(names(&screen), ["zoom", "actions", "zebra", "Horizon"]);
        assert_eq!(screen.shown_mod(), Some("zoom"));
        let g = screen.geo();
        press(&mut screen, &m, g.sort);
        assert_eq!(names(&screen), ["actions", "Horizon", "zebra", "zoom"]);
        press(&mut screen, &m, g.sort);
        assert_eq!(names(&screen), ["zoom", "zebra", "Horizon", "actions"]);
        press(&mut screen, &m, g.sort);
        press(&mut screen, &m, g.filter);
        assert_eq!(names(&screen), ["zoom"]);
        for _ in 0..3 {
            press(&mut screen, &m, g.filter);
        }
        assert_eq!(names(&screen).len(), 4);
        press(&mut screen, &m, g.search);
        assert!(screen.search_focused());
        screen.type_text(&m, "ZE");
        assert_eq!(names(&screen), ["zebra"]);
        assert_eq!(screen.shown_mod(), Some("zebra"));
        screen.erase(&m, 1);
        assert_eq!(names(&screen), ["zoom", "zebra", "Horizon"]);
        assert_eq!(screen.shown_mod(), Some("zebra"));
    }

    #[test]
    fn every_control_fits_and_does_what_it_says_at_every_size() {
        let atlas = atlas();
        let m = Measure(&atlas.font);
        for (width, height) in [(320, 240), (427, 240), (534, 240), (960, 540)] {
            let mut screen = ModsScreen::new(width, height, true, &mods());
            let g = screen.geo();
            for [x, y, w, h] in [g.search, g.sort, g.filter, g.list, g.panel, g.footer[0], g.footer[1]] {
                assert!(w > 0 && h > 0 && x >= 0 && x + w <= width && y >= 0 && y + h <= height);
            }
            assert!(g.list[0] + g.list[2] + SCROLLBAR_W + 2 <= g.panel[0]);
            assert_eq!(press(&mut screen, &m, g.footer[0]), Action::OpenFolder);
            assert_eq!(press(&mut screen, &m, g.footer[1]), Action::Back);
            // The icon of a row opens its settings, its text only chooses it.
            let row = |k: i32| [g.list[0], g.list[1] + 2 + k * ROW_STEP, 20, ROW_H];
            assert_eq!(press(&mut screen, &m, row(1)), Action::None);
            assert_eq!(screen.shown_mod(), Some("actions"));
            assert_eq!(press(&mut screen, &m, row(0)), Action::Config(0));
            let e = screen.current().unwrap().clone();
            let (items, content) = screen.page(&m, &e, g.panel[2]);
            let find = |action: &Action| {
                items.iter().find(|i| i.action == *action && !matches!(i.kind, Kind::Image(_))).unwrap().at
            };
            let link = Action::Link("https://example.org/zoom".into());
            for wanted in [Action::Config(0), link] {
                let [x, y, w, h] = find(&wanted);
                assert!(x >= 0 && x + w <= g.panel[2] && y + h <= content);
                screen.draw(&m, (0, 0), 0, 0);
                screen.panel.amount = 0.0;
                screen.scroll(f64::from(g.panel[0] + 1), f64::from(g.panel[1] + 1), -f64::from(y) / WHEEL_STEP);
                let shown = [g.panel[0] + x, g.panel[1] + y - screen.panel.amount as i32, w, h];
                assert_eq!(press(&mut screen, &m, shown), wanted, "{width}x{height}");
            }
        }
    }

    #[test]
    fn the_focus_and_the_keys_choose_rows_and_the_list_follows() {
        let mut list = mods();
        for i in 0..20 {
            let mut row = list.installed[1].clone();
            row.id = format!("more{i}");
            list.installed.push(row);
        }
        let atlas = atlas();
        let m = Measure(&atlas.font);
        let mut screen = ModsScreen::new(427, 240, false, &list);
        let g = screen.geo();
        let (x, _) = middle(g.list);
        assert!(screen.focus_row(x, f64::from(g.list[1] + 2 + ROW_STEP * 2), 0.0));
        assert_eq!(screen.shown_mod(), Some("zebra"));
        let status = screen.current().and_then(|e| e.status.as_ref()).map(Text::plain);
        assert_eq!(status.as_deref(), Some("Not loaded: boom"));
        assert!(!screen.focus_row(middle(g.search).0, middle(g.search).1, 0.0));
        for _ in 0..40 {
            screen.step(1);
        }
        assert_eq!(screen.shown_mod(), Some("Horizon"));
        assert_eq!(screen.list.amount, f64::from(screen.list_content() - g.list[3]));
        screen.step(-40);
        assert_eq!((screen.shown_mod(), screen.list.amount), (Some("zoom"), 0.0));
        // The page scrolls apart from the list.
        screen.draw(&m, (0, 0), 0, 0);
        let (px, py) = middle(g.panel);
        screen.scroll(px, py, -2.0);
        assert!(screen.panel.amount > 0.0 && screen.list.amount == 0.0);
        let (sx, sy) = middle(g.search);
        let (x, y) = screen.stick_scroll_point((sx as f32, sy as f32));
        assert!(hit(g.list, x.into(), y.into()));
    }
}
