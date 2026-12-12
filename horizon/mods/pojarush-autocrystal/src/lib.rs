use horizon_mod_sdk::{
    Mod, Registration, chat, game,
    input::{self, Event, ScreenKind},
    storage,
    ui::{self, ButtonWidget, SliderWidget, WidgetV2 as Widget},
};

const FILE: &str = "autocrystal.txt";
const CRYSTAL: &str = "minecraft:end_crystal";
const KEY: &str = "toggle";
const BASES: [&str; 2] = ["minecraft:obsidian", "minecraft:bedrock"];
const SEARCH_STEP: f32 = 0.05;
const MOVED_TOLERANCE: f32 = 0.6;
const BREAK_TIMEOUT_MS: f32 = 700.0;
const TARGET_TIMEOUT_MS: f32 = 900.0;
const MIN_SPEED: f32 = 20.0;
const RETRY_MS: f32 = 120.0;
const RETRY_COOLDOWN_MS: f32 = 150.0;
const MAX_ATTEMPTS: u8 = 4;

struct Spec {
    key: &'static str,
    label: [&'static str; 3],
    unit: &'static str,
    min: f32,
    max: f32,
    step: f32,
    default: f32,
    decimals: usize,
}

const SPECS: [Spec; 17] = [
    Spec { key: "start_min", label: ["Start delay (min)", "Atraso inicial (mín.)", "Atraso inicial (mín.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 0.0, decimals: 0 },
    Spec { key: "start_max", label: ["Start delay (max)", "Atraso inicial (máx.)", "Atraso inicial (máx.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 20.0, decimals: 0 },
    Spec { key: "hit_min", label: ["Hit delay (min)", "Atraso do golpe (mín.)", "Atraso do golpe (mín.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 0.0, decimals: 0 },
    Spec { key: "hit_max", label: ["Hit delay (max)", "Atraso do golpe (máx.)", "Atraso do golpe (máx.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 20.0, decimals: 0 },
    Spec { key: "back_min", label: ["Return delay (min)", "Atraso da volta (mín.)", "Atraso do regresso (mín.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 0.0, decimals: 0 },
    Spec { key: "back_max", label: ["Return delay (max)", "Atraso da volta (máx.)", "Atraso do regresso (máx.)"], unit: "ms", min: 0.0, max: 500.0, step: 10.0, default: 20.0, decimals: 0 },
    Spec { key: "up_speed", label: ["Camera speed up", "Velocidade da câmera ao subir", "Velocidade da câmara ao subir"], unit: "°/s", min: 40.0, max: 7200.0, step: 40.0, default: 2880.0, decimals: 0 },
    Spec { key: "back_speed", label: ["Camera speed back", "Velocidade da câmera ao voltar", "Velocidade da câmara ao regressar"], unit: "°/s", min: 40.0, max: 7200.0, step: 40.0, default: 2880.0, decimals: 0 },
    Spec { key: "smooth", label: ["Smoothing", "Suavização", "Suavização"], unit: "%", min: 0.0, max: 100.0, step: 5.0, default: 20.0, decimals: 0 },
    Spec { key: "variation", label: ["Speed variation", "Variação de velocidade", "Variação de velocidade"], unit: "%", min: 0.0, max: 50.0, step: 5.0, default: 15.0, decimals: 0 },
    Spec { key: "noise", label: ["Aim noise", "Ruído da mira", "Ruído da mira"], unit: "°", min: 0.0, max: 1.0, step: 0.05, default: 0.20, decimals: 2 },
    Spec { key: "margin", label: ["Margin past the hitbox", "Margem além da hitbox", "Margem além da hitbox"], unit: "°", min: 0.0, max: 1.0, step: 0.05, default: 0.10, decimals: 2 },
    Spec { key: "max_up", label: ["Max camera rise", "Subida máxima da câmera", "Subida máxima da câmara"], unit: "°", min: 1.0, max: 60.0, step: 1.0, default: 25.0, decimals: 0 },
    Spec { key: "reach", label: ["Max reach", "Alcance máximo", "Alcance máximo"], unit: "", min: 2.0, max: 6.0, step: 0.1, default: 3.0, decimals: 1 },
    Spec { key: "cps", label: ["Max hits per second", "Máx. golpes por segundo", "Máx. golpes por segundo"], unit: "", min: 1.0, max: 20.0, step: 1.0, default: 20.0, decimals: 0 },
    Spec { key: "skip", label: ["Skip chance", "Chance de pular", "Probabilidade de saltar"], unit: "%", min: 0.0, max: 30.0, step: 1.0, default: 0.0, decimals: 0 },
    Spec { key: "tolerance", label: ["Camera-move tolerance", "Tolerância ao mover a câmera", "Tolerância ao mover a câmara"], unit: "°", min: 0.2, max: 5.0, step: 0.1, default: MOVED_TOLERANCE, decimals: 1 },
];

const START_MIN: usize = 0;
const START_MAX: usize = 1;
const HIT_MIN: usize = 2;
const HIT_MAX: usize = 3;
const BACK_MIN: usize = 4;
const BACK_MAX: usize = 5;
const UP_SPEED: usize = 6;
const BACK_SPEED: usize = 7;
const SMOOTH: usize = 8;
const VARIATION: usize = 9;
const NOISE: usize = 10;
const MARGIN: usize = 11;
const MAX_UP: usize = 12;
const REACH: usize = 13;
const CPS: usize = 14;
const SKIP: usize = 15;
const TOLERANCE: usize = 16;

const FLAGS: [(&str, [&str; 3], bool); 6] = [
    ("enabled", ["Auto Crystal", "Auto Crystal", "Auto Crystal"], true),
    ("return", ["Return camera to the block", "Voltar a câmera para o bloco", "Regressar a câmara ao bloco"], true),
    ("wait_break", ["Wait for the crystal to break", "Esperar o cristal quebrar", "Esperar que o cristal parta"], false),
    ("stop_on_move", ["Stop when you move the camera", "Parar ao mexer a câmera", "Parar ao mexer a câmara"], true),
    ("notify", ["Toggle message in chat", "Mensagem no chat ao ligar/desligar", "Mensagem no chat ao ligar/desligar"], true),
    ("fast_place", ["Place crystals every tick", "Colocar cristais a cada tick", "Colocar cristais a cada tick"], true),
];
const F_ENABLED: usize = 0;
const F_RETURN: usize = 1;
const F_WAIT: usize = 2;
const F_STOP: usize = 3;
const F_NOTIFY: usize = 4;
const F_FAST: usize = 5;

const SLIDER_BASE: u32 = 100;
const RESET_ALL: u32 = 99;
const TEXT: [[&str; 5]; 3] = [
    ["On", "Off", "Reset to defaults", "Toggle Auto Crystal", "Auto Crystal"],
    ["Ligado", "Desligado", "Restaurar padrões", "Ligar/desligar Auto Crystal", "Auto Crystal"],
    ["Ligado", "Desligado", "Repor predefinições", "Ligar/desligar Auto Crystal", "Auto Crystal"],
];

fn lang() -> usize {
    match ui::language().as_str() {
        "pt_br" => 1,
        "pt_pt" => 2,
        _ => 0,
    }
}

#[derive(Clone, Copy)]
struct Vec3 {
    x: f64,
    y: f64,
    z: f64,
}

#[derive(Clone, Copy)]
struct Aabb {
    min: Vec3,
    max: Vec3,
}

fn direction(yaw: f32, pitch: f32) -> Vec3 {
    let (yaw, pitch) = ((yaw as f64).to_radians(), (pitch as f64).to_radians());
    Vec3 { x: -yaw.sin() * pitch.cos(), y: -pitch.sin(), z: yaw.cos() * pitch.cos() }
}

fn entry(eye: Vec3, dir: Vec3, b: Aabb) -> Option<f64> {
    let mut near = f64::NEG_INFINITY;
    let mut far = f64::INFINITY;
    for (o, d, lo, hi) in [(eye.x, dir.x, b.min.x, b.max.x), (eye.y, dir.y, b.min.y, b.max.y), (eye.z, dir.z, b.min.z, b.max.z)] {
        if d.abs() < 1e-12 {
            if o < lo || o > hi {
                return None;
            }
            continue;
        }
        let (a, c) = ((lo - o) / d, (hi - o) / d);
        near = near.max(a.min(c));
        far = far.min(a.max(c));
    }
    (near <= far && far >= 0.0).then_some(near.max(0.0))
}

struct Rng(u32);

impl Rng {
    fn next(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 17;
        self.0 ^= self.0 << 5;
        (self.0 >> 8) as f32 / 16_777_216.0
    }
    fn between(&mut self, a: f32, b: f32) -> f32 {
        let (lo, hi) = if a <= b { (a, b) } else { (b, a) };
        lo + (hi - lo) * self.next()
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Phase {
    Idle,
    Start(f32),
    Rise,
    Hit(f32),
    Broken(f32),
    Back(f32),
}

struct Cycle {
    block: [i32; 3],
    home: (f32, f32),
    speed: f32,
    noise_sign: f32,
    waited: f32,
    attempts: u8,
}

struct AutoCrystal {
    values: [f32; 17],
    flags: [bool; 6],
    phase: Phase,
    cycle: Option<Cycle>,
    last_set: Option<(f32, f32)>,
    clock: f32,
    last_hit: f32,
    rng: Rng,
    blocked_until_release: bool,
    tick_now: u64,
    aim_tick: u64,
    attack_tick: u64,
    use_tick: u64,
    retry_at: f32,
}

impl AutoCrystal {
    fn defaults() -> Self {
        let mut values = [0.0; 17];
        for (v, s) in values.iter_mut().zip(SPECS.iter()) {
            *v = s.default;
        }
        let mut flags = [false; 6];
        for (f, s) in flags.iter_mut().zip(FLAGS.iter()) {
            *f = s.2;
        }
        flags[F_ENABLED] = false;
        Self { values, flags, phase: Phase::Idle, cycle: None, last_set: None, clock: 0.0, last_hit: -10_000.0, rng: Rng(0x9E37_79B9), blocked_until_release: false, tick_now: 0, aim_tick: 0, attack_tick: 0, use_tick: 0, retry_at: 0.0 }
    }

    fn load() -> Self {
        let mut m = Self::defaults();
        if let Some(text) = storage::get(FILE).and_then(|v| String::from_utf8(v).ok()) {
            for line in text.lines() {
                let Some((k, v)) = line.split_once('=') else { continue };
                let (k, v) = (k.trim(), v.trim());
                if let Some(i) = SPECS.iter().position(|s| s.key == k) {
                    if let Ok(n) = v.parse::<f32>() {
                        let s = &SPECS[i];
                        m.values[i] = n.clamp(s.min, s.max);
                    }
                } else if let Some(i) = FLAGS.iter().position(|s| s.0 == k) {
                    m.flags[i] = v == "1";
                }
            }
        }
        m
    }

    fn save(&self) {
        let mut text = String::new();
        for (s, v) in SPECS.iter().zip(self.values.iter()) {
            text.push_str(&format!("{}={:.2}\n", s.key, v));
        }
        for (s, f) in FLAGS.iter().zip(self.flags.iter()) {
            text.push_str(&format!("{}={}\n", s.0, u32::from(*f)));
        }
        let _ = storage::set(FILE, text.as_bytes());
    }

    fn v(&self, i: usize) -> f32 {
        self.values[i]
    }

    fn page(&self) {
        let l = lang();
        let t = TEXT[l];
        let on_off = |b: bool| if b { t[0] } else { t[1] };
        let mut widgets = Vec::new();
        widgets.push(Widget::Button(ButtonWidget { id: 0, label: format!("{}: {}", FLAGS[F_ENABLED].1[l], on_off(self.flags[F_ENABLED])) }));
        for (i, s) in SPECS.iter().enumerate() {
            let steps = ((s.max - s.min) / s.step).round() as u32;
            let position = (((self.values[i] - s.min) / s.step).round() as u32).min(steps);
            widgets.push(Widget::Slider(SliderWidget {
                id: SLIDER_BASE + i as u32,
                label: format!("{}: {:.*} {}", s.label[l], s.decimals, self.values[i], s.unit).trim_end().to_owned(),
                steps,
                position,
            }));
        }
        for i in 1..FLAGS.len() {
            widgets.push(Widget::Button(ButtonWidget { id: i as u32, label: format!("{}: {}", FLAGS[i].1[l], on_off(self.flags[i])) }));
        }
        widgets.push(Widget::Button(ButtonWidget { id: RESET_ALL, label: t[2].into() }));
        ui::set_settings_v2(&widgets);
        let mut resets: Vec<u32> = (0..FLAGS.len() as u32).collect();
        resets.extend((0..SPECS.len() as u32).map(|i| SLIDER_BASE + i));
        ui::set_resets(&resets);
    }

    fn reset_id(&mut self, id: u32) {
        let d = Self::defaults();
        if let Some(i) = id.checked_sub(SLIDER_BASE).map(|i| i as usize).filter(|i| *i < SPECS.len()) {
            self.values[i] = d.values[i];
        } else if (id as usize) < FLAGS.len() {
            self.flags[id as usize] = if id as usize == F_ENABLED { self.flags[F_ENABLED] } else { d.flags[id as usize] };
        }
    }

    fn delay(&mut self, lo: usize, hi: usize) -> f32 {
        self.rng.between(self.v(lo), self.v(hi))
    }

    fn crystal_at(entities: &[game::Entity], block: [i32; 3]) -> Option<&game::Entity> {
        let (cx, cz) = (block[0] as f64 + 0.5, block[2] as f64 + 0.5);
        let top = block[1] as f64 + 1.0;
        entities.iter().find(|e| e.kind == CRYSTAL && (e.x - cx).abs() < 0.6 && (e.z - cz).abs() < 0.6 && (e.min_y - top).abs() < 0.7)
    }

    fn block_of(crystal: &game::Entity) -> [i32; 3] {
        [crystal.x.floor() as i32, (crystal.min_y + 0.25).floor() as i32 - 1, crystal.z.floor() as i32]
    }

    fn eye(entities: &[game::Entity], p: &game::Player) -> Vec3 {
        entities
            .iter()
            .find(|e| e.mine)
            .map(|e| Vec3 { x: e.x, y: e.min_y + e.eye_height as f64, z: e.z })
            .unwrap_or(Vec3 { x: p.x, y: p.y + 1.62, z: p.z })
    }

    fn reaches(&self, eye: Vec3, yaw: f32, pitch: f32, block: [i32; 3], crystal: &game::Entity) -> bool {
        let hit = Aabb {
            min: Vec3 { x: crystal.min_x, y: crystal.min_y, z: crystal.min_z },
            max: Vec3 { x: crystal.max_x, y: crystal.max_y, z: crystal.max_z },
        };
        let solid = Aabb {
            min: Vec3 { x: block[0] as f64, y: block[1] as f64, z: block[2] as f64 },
            max: Vec3 { x: block[0] as f64 + 1.0, y: block[1] as f64 + 1.0, z: block[2] as f64 + 1.0 },
        };
        let dir = direction(yaw, pitch);
        entry(eye, dir, hit).is_some_and(|t| t <= self.v(REACH) as f64 && entry(eye, dir, solid).is_none_or(|b| t + 1e-3 < b))
    }

    fn solve(&self, eye: Vec3, yaw: f32, home_pitch: f32, block: [i32; 3], crystal: &game::Entity) -> Option<f32> {
        let max_up = self.v(MAX_UP);
        let mut up = 0.0;
        while up <= max_up {
            let pitch = (home_pitch - up).max(-90.0);
            if self.reaches(eye, yaw, pitch, block, crystal) {
                let aimed = (pitch - self.v(MARGIN)).max(-90.0);
                return Some(if self.reaches(eye, yaw, aimed, block, crystal) { aimed } else { pitch });
            }
            up += SEARCH_STEP;
        }
        None
    }

    fn step_toward(&self, current: f32, target: f32, speed: f32, seconds: f32, zone: f32) -> f32 {
        let remaining = target - current;
        let distance = remaining.abs();
        let factor = if zone > 0.01 { (distance / zone).clamp(0.12, 1.0) } else { 1.0 };
        let velocity = (speed * factor).max(MIN_SPEED);
        let step = (velocity * seconds).min(distance);
        current + remaining.signum() * step
    }

    fn send(&mut self, yaw: f32, pitch: f32) {
        input::aim(yaw, pitch);
        self.last_set = Some((yaw, pitch));
        self.aim_tick = self.tick_now;
    }

    fn abort(&mut self) {
        self.phase = Phase::Idle;
        self.cycle = None;
        self.last_set = None;
    }

    fn frame_logic(&mut self, seconds: f32) {
        self.clock += seconds * 1000.0;
        let ms = seconds * 1000.0;
        let active = self.flags[F_ENABLED];
        let screen_ok = matches!(input::current_screen(), ScreenKind::Playing);
        let Some(p) = game::get_player() else {
            self.abort();
            return;
        };
        if !screen_ok {
            self.abort();
            return;
        }
        let holding = input::mapping("key.use").is_some_and(|m| m.down);
        let crystal_in_hand = input::held().is_some_and(|h| h.id == CRYSTAL);
        let ready = active && holding && crystal_in_hand && !self.blocked_until_release;
        if !holding {
            self.blocked_until_release = false;
        }

        if let (Some((ly, lp)), Some(_)) = (self.last_set, self.cycle.as_ref())
            && self.flags[F_STOP]
            && self.tick_now > self.aim_tick
            && ((p.yaw - ly).abs() > self.v(TOLERANCE) || (p.pitch - lp).abs() > self.v(TOLERANCE))
        {
            self.abort();
            return;
        }

        let entities = game::entities(8.0);
        let mut ms = ms;
        for _ in 0..3 {
            let before = self.phase;
            self.step(seconds, ms, ready, &p, &entities);
            ms = 0.0;
            if self.phase == before || self.phase == Phase::Idle {
                break;
            }
        }
    }

    fn step(&mut self, seconds: f32, ms: f32, ready: bool, p: &game::Player, entities: &[game::Entity]) {
        let view = self.last_set.unwrap_or((p.yaw, p.pitch));
        match self.phase {
            Phase::Idle => {
                if !ready || self.clock < self.retry_at {
                    return;
                }
                let aimed = game::raycast(6.0).filter(|h| BASES.contains(&h.block.as_str())).map(|h| [h.block_x, h.block_y, h.block_z]);
                let reach = self.v(REACH) as f64;
                let eye = Self::eye(entities, p);
                let near = |e: &game::Entity| {
                    let (dx, dy, dz) = (e.x - eye.x, (e.min_y + 1.0) - eye.y, e.z - eye.z);
                    (dx * dx + dy * dy + dz * dz).sqrt() <= reach + 1.5
                };
                let block = match aimed {
                    Some(b) if Self::crystal_at(entities, b).is_some() => Some(b),
                    _ => entities.iter().find(|e| e.kind == CRYSTAL && e.targeted && near(e)).map(Self::block_of),
                };
                let Some(block) = block else {
                    if aimed.is_some() && self.flags[F_FAST] && self.tick_now != self.use_tick {
                        input::use_item();
                        self.use_tick = self.tick_now;
                    }
                    return;
                };
                if self.rng.next() * 100.0 < self.v(SKIP) {
                    self.blocked_until_release = true;
                    return;
                }
                let variation = self.v(VARIATION) / 100.0;
                let speed = self.v(UP_SPEED) * (1.0 + self.rng.between(-variation, variation));
                let sign = if self.rng.next() < 0.5 { -1.0 } else { 1.0 };
                self.cycle = Some(Cycle { block, home: (p.yaw, p.pitch), speed, noise_sign: sign, waited: 0.0, attempts: 0 });
                self.phase = Phase::Start(self.delay(START_MIN, START_MAX));
            }
            Phase::Start(left) => {
                if !ready {
                    self.abort();
                    return;
                }
                let left = left - ms;
                self.phase = if left <= 0.0 { Phase::Rise } else { Phase::Start(left) };
            }
            Phase::Rise => {
                let Some(cycle) = self.cycle.as_mut() else {
                    self.abort();
                    return;
                };
                cycle.waited += ms;
                let block = cycle.block;
                let home = cycle.home;
                let speed = cycle.speed;
                let sign = cycle.noise_sign;
                let waited = cycle.waited;
                let Some(crystal) = Self::crystal_at(entities, block) else {
                    self.phase = Phase::Back(self.delay(BACK_MIN, BACK_MAX));
                    return;
                };
                if !ready && !self.flags[F_RETURN] {
                    self.abort();
                    return;
                }
                let eye = Self::eye(entities, p);
                let Some(target) = self.solve(eye, home.0, home.1, block, crystal) else {
                    self.retry_at = self.clock + RETRY_COOLDOWN_MS;
                    self.phase = Phase::Back(self.delay(BACK_MIN, BACK_MAX));
                    return;
                };
                let zone = self.v(SMOOTH) * 0.3;
                let pitch = self.step_toward(view.1, target, speed, seconds, zone);
                let total = (home.1 - target).abs().max(0.01);
                let progress = ((home.1 - pitch).abs() / total).clamp(0.0, 1.0);
                let yaw_noise = sign * self.v(NOISE) * (progress * std::f32::consts::PI).sin();
                self.send(home.0 + yaw_noise, pitch);
                if (pitch - target).abs() < 0.05 {
                    self.phase = Phase::Hit(self.delay(HIT_MIN, HIT_MAX));
                } else if waited > TARGET_TIMEOUT_MS {
                    self.retry_at = self.clock + RETRY_COOLDOWN_MS;
                    self.phase = Phase::Back(self.delay(BACK_MIN, BACK_MAX));
                }
            }
            Phase::Hit(left) => {
                let left = left - ms;
                if self.cycle.is_none() {
                    self.abort();
                    return;
                }
                let block = self.cycle.as_ref().map_or([0; 3], |c| c.block);
                let Some(crystal) = Self::crystal_at(entities, block) else {
                    self.phase = Phase::Back(self.delay(BACK_MIN, BACK_MAX));
                    return;
                };
                if left > 0.0 {
                    self.phase = Phase::Hit(left);
                    return;
                }
                let settled = self.tick_now > self.aim_tick;
                if !settled {
                    self.phase = Phase::Hit(0.0);
                    return;
                }
                if !crystal.targeted {
                    if self.tick_now > self.aim_tick + 2 {
                        self.phase = Phase::Rise;
                    } else {
                        self.phase = Phase::Hit(0.0);
                    }
                    return;
                }
                let interval = 1000.0 / self.v(CPS).max(1.0);
                if self.clock - self.last_hit < interval || self.tick_now == self.attack_tick {
                    self.phase = Phase::Hit(0.0);
                    return;
                }
                input::attack();
                self.last_hit = self.clock;
                self.attack_tick = self.tick_now;
                if let Some(c) = self.cycle.as_mut() {
                    c.waited = 0.0;
                    c.attempts += 1;
                }
                self.phase = Phase::Broken(0.0);
            }
            Phase::Broken(waited) => {
                let Some(cycle) = self.cycle.as_ref() else {
                    self.abort();
                    return;
                };
                let attempts = cycle.attempts;
                let gone = Self::crystal_at(entities, cycle.block).is_none();
                let waited = waited + ms;
                let executed = self.tick_now > self.attack_tick;
                self.phase = if gone || (executed && !self.flags[F_WAIT]) || waited > BREAK_TIMEOUT_MS {
                    Phase::Back(self.delay(BACK_MIN, BACK_MAX))
                } else if executed && waited > RETRY_MS && attempts < MAX_ATTEMPTS {
                    Phase::Hit(0.0)
                } else {
                    Phase::Broken(waited)
                };
            }
            Phase::Back(left) => {
                let Some(cycle) = self.cycle.as_ref() else {
                    self.abort();
                    return;
                };
                let home = cycle.home;
                if !self.flags[F_RETURN] {
                    self.abort();
                    return;
                }
                let left = left - ms;
                if left > 0.0 {
                    self.phase = Phase::Back(left);
                    return;
                }
                self.phase = Phase::Back(0.0);
                let variation = self.v(VARIATION) / 100.0;
                let speed = self.v(BACK_SPEED) * (1.0 + self.rng.between(-variation, variation));
                let zone = self.v(SMOOTH) * 0.3;
                let pitch = self.step_toward(view.1, home.1, speed, seconds, zone);
                let yaw = self.step_toward(view.0, home.0, speed, seconds, zone);
                self.send(yaw, pitch);
                if (pitch - home.1).abs() < 0.02 && (yaw - home.0).abs() < 0.02 {
                    self.send(home.0, home.1);
                    self.abort();
                }
            }
        }
    }
}

impl Mod for AutoCrystal {
    fn init() -> Result<(Self, Registration), String> {
        let m = AutoCrystal::load();
        let _ = input::register_key(KEY, TEXT[lang()][3], "key.keyboard.unknown");
        m.page();
        Ok((m, Registration::new().on_tick().on_frame()))
    }

    fn tick(&mut self, tick: u64) {
        self.tick_now = tick;
        for event in input::poll() {
            if let Event::KeyDown(k) = &event
                && k == KEY
            {
                self.flags[F_ENABLED] = !self.flags[F_ENABLED];
                if !self.flags[F_ENABLED] {
                    self.abort();
                }
                if self.flags[F_NOTIFY] {
                    let t = TEXT[lang()];
                    chat::show(&format!("{}: {}", t[4], if self.flags[F_ENABLED] { t[0] } else { t[1] }));
                }
                self.save();
                self.page();
            }
        }
    }

    fn frame(&mut self, seconds: f32) {
        if self.flags[F_ENABLED] || self.phase != Phase::Idle {
            self.frame_logic(seconds.min(0.1));
        }
    }

    fn ui_select(&mut self, id: u32, row: u32) {
        if row == u32::MAX {
            self.reset_id(id);
        } else if id == RESET_ALL {
            let enabled = self.flags[F_ENABLED];
            *self = Self::defaults();
            self.flags[F_ENABLED] = enabled;
        } else if let Some(i) = id.checked_sub(SLIDER_BASE).map(|i| i as usize).filter(|i| *i < SPECS.len()) {
            let s = &SPECS[i];
            self.values[i] = (s.min + row as f32 * s.step).clamp(s.min, s.max);
            for (lo, hi) in [(START_MIN, START_MAX), (HIT_MIN, HIT_MAX), (BACK_MIN, BACK_MAX)] {
                if self.values[lo] > self.values[hi] {
                    if i == lo {
                        self.values[hi] = self.values[lo];
                    } else if i == hi {
                        self.values[lo] = self.values[hi];
                    }
                }
            }
        } else if (id as usize) < FLAGS.len() {
            self.flags[id as usize] = !self.flags[id as usize];
            if id as usize == F_ENABLED && !self.flags[F_ENABLED] {
                self.abort();
            }
        } else {
            return;
        }
        self.save();
        self.page();
    }

    fn ui_settings_opened(&mut self) {
        self.page();
    }
}

horizon_mod_sdk::export_mod!(AutoCrystal);
