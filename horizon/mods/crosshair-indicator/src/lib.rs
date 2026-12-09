use horizon_mod_sdk::{
    Mod, Registration, game,
    render::{self, FillShape, Rect, Shape},
};

const PLAYER: &str = "minecraft:player";
const SIZE: f32 = 15.0;
const RANGE: f32 = 8.0;
const PIXELS: [(f32, f32); 12] = [
    (4.0, 4.0),
    (5.0, 4.0),
    (9.0, 4.0),
    (10.0, 4.0),
    (4.0, 5.0),
    (10.0, 5.0),
    (4.0, 9.0),
    (10.0, 9.0),
    (4.0, 10.0),
    (5.0, 10.0),
    (9.0, 10.0),
    (10.0, 10.0),
];

struct CrosshairIndicator {
    shown: Option<(f32, f32)>,
}

impl CrosshairIndicator {
    fn on_player() -> bool {
        if game::camera().perspective != game::Perspective::FirstPerson {
            return false;
        }
        game::entities(RANGE).iter().any(|e| e.targeted && !e.mine && e.kind == PLAYER)
    }

    fn update(&mut self) {
        let want = Self::on_player().then(render::gui_size);
        if want == self.shown {
            return;
        }
        self.shown = want;
        let Some((w, h)) = want else {
            render::set_hud(&[]);
            return;
        };
        let x0 = ((w - SIZE) / 2.0).floor();
        let y0 = ((h - SIZE) / 2.0).floor();
        let shapes: Vec<Shape> = PIXELS
            .iter()
            .map(|&(x, y)| {
                Shape::Fill(FillShape {
                    rect: Rect { x: x0 + x, y: y0 + y, w: 1.0, h: 1.0 },
                    color: 0xFFFF_FFFF,
                })
            })
            .collect();
        render::set_hud(&shapes);
    }
}

impl Mod for CrosshairIndicator {
    fn init() -> Result<(Self, Registration), String> {
        Ok((CrosshairIndicator { shown: None }, Registration::new().on_tick()))
    }

    fn tick(&mut self, _tick: u64) {
        self.update();
    }
}

horizon_mod_sdk::export_mod!(CrosshairIndicator);
