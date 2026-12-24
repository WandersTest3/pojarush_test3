// game-module-cfg: target_os = "android"
//! Android input: the overlay's command lines and look deltas (android.rs), and touches on
//! the game surface as a mouse while no world holds the pointer (menus, inventories).
use super::{Game, Screen};
use crate::android::{self, Input};
use std::{cell::Cell, time::Instant};
use winit::{
    application::ApplicationHandler,
    dpi::PhysicalPosition,
    event::{DeviceId, ElementState, MouseButton, MouseScrollDelta, Touch, TouchPhase, WindowEvent},
    event_loop::ActiveEventLoop,
    window::WindowId,
};

/// The finger that acts as the mouse, and a second one that scrolls.
#[derive(Clone, Copy, Default)]
struct TouchPointer {
    primary: Option<u64>,
    scroll: Option<(u64, f64)>,
    /// The mouse finger's press, held back until it stays down `PRESS_DELAY_MS`, moves
    /// `PRESS_SLOP` pixels or lifts: a second finger landing first makes it a scroll, and a
    /// press that went out would already have clicked the button under it.
    pending: Option<(Instant, f64, f64)>,
}

thread_local! {
    static POINTER: Cell<TouchPointer> = Cell::new(TouchPointer::default());
    /// The last frame, the smooth ones in a row, and since when everything is loaded.
    static SMOOTH: Cell<(Option<Instant>, u32, Option<Instant>)> =
        const { Cell::new((None, 0, None)) };
    static FIELD: Cell<Option<f32>> = const { Cell::new(None) };
}

const PRESS_DELAY_MS: u128 = 120;
const PRESS_SLOP: f64 = 12.0;
const READY_FRAMES: u32 = 12;
const READY_GAP_MS: u128 = 90;
const READY_ANYWAY_MS: u128 = 2500;

impl Game<'_> {
    pub(super) fn android_frame(&mut self, event_loop: &ActiveEventLoop) {
        android::set_captured(self.captured && self.screen == Screen::Playing);
        android::set_gui_scale(self.settings.gui_scale, self.settings.force_unicode);
        let typing = self.pad_typing()
            || self.screen == Screen::CommandBlock
            || (self.screen == Screen::Options && self.ui.options.typing())
            || self.mod_browser_typing()
            || self.title.as_mut().is_some_and(|t| t.has_caret_field());
        android::set_typing(typing);
        let drawn = match horizon_client_render::ui::take_field() {
            Some(b) if typing => {
                FIELD.set(Some(b));
                Some(b)
            }
            _ if typing => FIELD.get(),
            _ => {
                FIELD.set(None);
                None
            }
        };
        let (_, gui_h) = self.gui_size();
        let bottom = if !typing {
            0.0
        } else if self.screen == Screen::Chat {
            gui_h
        } else if self.sign_edit.is_some() {
            drawn.unwrap_or(135.0)
        } else if matches!(self.book, Some(super::books::BookScreen::Edit { .. })) {
            drawn.unwrap_or(170.0)
        } else {
            drawn.unwrap_or(gui_h)
        };
        android::set_field(if gui_h > 0.0 { bottom / gui_h } else { 1.0 });
        // A line of text and the box around it; signs and books are written all over.
        const FIELD_H: f32 = 24.0;
        let page = self.sign_edit.is_some() || matches!(self.book, Some(super::books::BookScreen::Edit { .. }));
        let top = if page || gui_h <= 0.0 { 0.0 } else { (bottom - FIELD_H) / gui_h };
        android::set_field_top(top);
        let master = if android::in_background() { 0.0 } else { self.settings.master_volume };
        if self.audio.master != master {
            self.audio.master = master;
        }
        if !android::ready() {
            let loaded = self.rest_loader.is_none()
                && self.res.rest.get().is_some()
                && self.renderer.is_some();
            let now = Instant::now();
            let (last, count, since) = SMOOTH.get();
            let since = if loaded { since.or(Some(now)) } else { None };
            let smooth = last.is_some_and(|l| now.duration_since(l).as_millis() < READY_GAP_MS);
            let count = if loaded && smooth { count + 1 } else { 0 };
            SMOOTH.set((Some(now), count, since));
            // A phone that never draws this fast shows its title all the same.
            if count >= READY_FRAMES
                || since.is_some_and(|s| now.duration_since(s).as_millis() >= READY_ANYWAY_MS)
            {
                android::set_ready();
            }
        }
        if let Some(size) = self.window.as_ref().map(|w| w.inner_size()) {
            android::set_surface(size.width, size.height);
        }
        let mut pointer = POINTER.get();
        if let Some((at, _, _)) = pointer.pending
            && at.elapsed().as_millis() >= PRESS_DELAY_MS
        {
            pointer.pending = None;
            POINTER.set(pointer);
            self.android_press(event_loop);
        }
        for input in android::take_input() {
            match input {
                Input::Look(x, y) => {
                    if self.pending_save.is_none()
                        && self.captured
                        && self.screen == Screen::Playing
                    {
                        self.mouse.on_move(0.0, 0.0, x, y, true, true);
                        self.last_input = Instant::now();
                    }
                }
                Input::Wheel(lines) => {
                    if let Some(id) = self.window.as_ref().map(|w| w.id()) {
                        let device_id = DeviceId::dummy();
                        super::touch_wheel::with_touch_wheel(|| {
                            self.window_event(
                                event_loop,
                                id,
                                WindowEvent::MouseWheel {
                                    device_id,
                                    delta: MouseScrollDelta::LineDelta(0.0, lines),
                                    phase: TouchPhase::Moved,
                                },
                            )
                        });
                    }
                }
                Input::Cursor(x, y) => {
                    if let Some(id) = self.window.as_ref().map(|w| w.id()) {
                        let (sx, sy) = android::scale();
                        self.window_event(
                            event_loop,
                            id,
                            WindowEvent::CursorMoved {
                                device_id: DeviceId::dummy(),
                                position: PhysicalPosition::new(x * sx, y * sy),
                            },
                        );
                    }
                }
                Input::Button(button, down) => {
                    if let Some(id) = self.window.as_ref().map(|w| w.id()) {
                        let button = match button {
                            1 => MouseButton::Right,
                            2 => MouseButton::Middle,
                            _ => MouseButton::Left,
                        };
                        let state = if down {
                            ElementState::Pressed
                        } else {
                            ElementState::Released
                        };
                        self.window_event(
                            event_loop,
                            id,
                            WindowEvent::MouseInput {
                                device_id: DeviceId::dummy(),
                                state,
                                button,
                            },
                        );
                    }
                    self.last_input = Instant::now();
                }
                // The controls have already sent the key-up of every key they held, as window
                // events, which get here before this queued line: releasing the keys now would
                // drop the ones they hold again right after (a toggled Shift).
                Input::Command(line) if line == "release" => {
                    self.left = false;
                    self.right = false;
                    self.agent_mouse_holds = [false; 2];
                }
                Input::Command(line) => {
                    let (reply, _answer) = std::sync::mpsc::channel();
                    if let Err(e) = self.control_command(&line, &reply, event_loop) {
                        log::debug!("overlay command {line:?}: {e}");
                    }
                    self.last_input = Instant::now();
                }
            }
        }
    }

    pub(super) fn android_touch(&mut self, event_loop: &ActiveEventLoop, id: WindowId, touch: Touch) {
        if self.captured && self.screen == Screen::Playing {
            return;
        }
        let mut pointer = POINTER.get();
        let device_id = touch.device_id;
        let (sx, sy) = android::scale();
        let position = PhysicalPosition::new(touch.location.x * sx, touch.location.y * sy);
        let moved = WindowEvent::CursorMoved {
            device_id,
            position,
        };
        let button = |state| WindowEvent::MouseInput {
            device_id,
            state,
            button: MouseButton::Left,
        };
        let mut events = Vec::new();
        match touch.phase {
            TouchPhase::Started => {
                if pointer.primary.is_none() {
                    pointer.primary = Some(touch.id);
                    pointer.pending = Some((Instant::now(), position.x, position.y));
                    events.push(moved.clone());
                } else if pointer.scroll.is_none() {
                    pointer.scroll = Some((touch.id, position.y));
                    if pointer.pending.take().is_none() {
                        events.push(button(ElementState::Released));
                    }
                }
            }
            TouchPhase::Moved => {
                if let Some((finger, last)) = pointer.scroll
                    && finger == touch.id
                {
                    pointer.scroll = Some((finger, position.y));
                    let delta = MouseScrollDelta::PixelDelta(PhysicalPosition::new(
                        0.0,
                        position.y - last,
                    ));
                    events.push(WindowEvent::MouseWheel {
                        device_id,
                        delta,
                        phase: TouchPhase::Moved,
                    });
                } else if pointer.primary == Some(touch.id)
                    && pointer.scroll.is_none()
                {
                    if let Some((_, x, y)) = pointer.pending
                        && (position.x - x).hypot(position.y - y) >= PRESS_SLOP
                    {
                        pointer.pending = None;
                        events.push(button(ElementState::Pressed));
                    }
                    events.push(moved.clone());
                }
            }
            TouchPhase::Ended | TouchPhase::Cancelled => {
                if pointer.scroll.is_some_and(|(f, _)| f == touch.id) {
                    pointer.scroll = None;
                } else if pointer.primary == Some(touch.id) {
                    pointer.primary = None;
                    if pointer.scroll.take().is_none() {
                        events.push(moved.clone());
                        if pointer.pending.take().is_some() {
                            events.push(button(ElementState::Pressed));
                        }
                        events.push(button(ElementState::Released));
                    }
                    pointer.pending = None;
                }
            }
        }
        POINTER.set(pointer);
        for event in events {
            if matches!(event, WindowEvent::MouseWheel { .. }) {
                super::touch_wheel::with_touch_wheel(|| self.window_event(event_loop, id, event));
            } else {
                self.window_event(event_loop, id, event);
            }
        }
    }

    /// The held-back press of the mouse finger, once it is a press and not a scroll.
    fn android_press(&mut self, event_loop: &ActiveEventLoop) {
        if let Some(id) = self.window.as_ref().map(|w| w.id()) {
            self.window_event(
                event_loop,
                id,
                WindowEvent::MouseInput {
                    device_id: DeviceId::dummy(),
                    state: ElementState::Pressed,
                    button: MouseButton::Left,
                },
            );
        }
    }
}
