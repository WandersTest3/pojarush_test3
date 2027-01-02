//! Cache the sidebar's CPU layout, not its pixels. Text shaping and drawing
//! still happen on every frame; dynamic glyphs and mod hooks remain live.
use super::{SidebarLine, sidebar_draws};
use crate::{font::Font, hud_layout::GuiDraw, text::Text};
use std::borrow::Cow;

#[derive(PartialEq, Eq)]
struct LayoutKey {
    size: [i32; 2],
    font_epoch: u64,
    bidirectional: bool,
    background: u32,
    header: u32,
}

struct Entry {
    key: LayoutKey,
    contents: (Text, Vec<SidebarLine>),
    draws: Vec<GuiDraw>,
}

/// The most recent ordinary sidebar layout. Retains at most one 15-row HUD
/// and only its visual spans. A changed score, text hook, font, direction,
/// window size or backdrop recomputes exactly the usual vanilla layout.
#[derive(Default)]
pub struct SidebarLayoutCache {
    entry: Option<Entry>,
    misses: u8,
    bypass_frames: u16,
}

fn cacheable((title, lines): &(Text, Vec<SidebarLine>)) -> bool {
    if lines.len() > 15 {
        return false;
    }
    // A server can supply a very large text component. Do not keep its
    // source tree or interactive/inline objects alive in a render cache.
    let mut bytes = 0usize;
    let mut spans = 0usize;
    for text in std::iter::once(title).chain(lines.iter().flat_map(|row| [&row.name, &row.score])) {
        for span in &text.spans {
            spans += 1;
            bytes = bytes.saturating_add(span.text.len());
            let style = &span.style;
            bytes = bytes.saturating_add(style.font.as_ref().map_or(0, String::len));
            if spans > 256
                || bytes > 16 * 1024
                || style.inline_object.is_some()
                || style.click.is_some()
                || style.hover.is_some()
                || style.hover_item.is_some()
                || style.hover_entity.is_some()
                || style.insertion.is_some()
            {
                return false;
            }
        }
    }
    true
}

fn visual_only((title, lines): (Text, Vec<SidebarLine>)) -> (Text, Vec<SidebarLine>) {
    let flatten = |text: Text| Text::from_spans(text.spans.clone());
    (
        flatten(title),
        lines
            .into_iter()
            .map(|row| SidebarLine {
                name: flatten(row.name),
                score: flatten(row.score),
                value: row.value,
            })
            .collect(),
    )
}

impl SidebarLayoutCache {
    pub fn clear(&mut self) {
        *self = Self::default();
    }

    /// Reuse the layout only when the *current post-hook visual contents*
    /// and all layout inputs match. The caller still paints on every frame.
    pub fn draws(
        &mut self,
        w: i32,
        h: i32,
        contents: (Text, Vec<SidebarLine>),
        font: &Font,
        background: u32,
        header: u32,
    ) -> Cow<'_, [GuiDraw]> {
        // A mod may deliberately animate the contents every frame. Avoid
        // extra cloning on such a stream; periodically try again.
        if self.bypass_frames > 0 {
            self.bypass_frames -= 1;
            return Cow::Owned(sidebar_draws(w, h, contents, font, background, header));
        }
        let key = LayoutKey {
            size: [w, h],
            font_epoch: font.epoch(),
            bidirectional: crate::lang::bidirectional(),
            background,
            header,
        };

        if self
            .entry
            .as_ref()
            .is_some_and(|entry| entry.key == key && entry.contents == contents)
        {
            self.misses = 0;
            return Cow::Borrowed(&self.entry.as_ref().expect("entry checked").draws);
        }
        if self.entry.is_some() {
            self.misses += 1;
            if self.misses >= 3 {
                self.clear();
                self.bypass_frames = 60;
                return Cow::Owned(sidebar_draws(w, h, contents, font, background, header));
            }
        }
        if !cacheable(&contents) {
            self.clear();
            return Cow::Owned(sidebar_draws(w, h, contents, font, background, header));
        }
        // Layout/painting reads the rendered spans, not the source tree.
        let contents = visual_only(contents);
        let draws = sidebar_draws(w, h, contents.clone(), font, background, header);
        self.entry = Some(Entry {
            key,
            contents,
            draws,
        });
        Cow::Borrowed(&self.entry.as_ref().expect("entry installed").draws)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn font() -> Font {
        Font::metrics(&horizon_assets::resource_source::ResourceSource::default())
    }

    fn contents(score: i32) -> (Text, Vec<SidebarLine>) {
        (
            Text::literal("SKYBLOCK"),
            vec![SidebarLine {
                name: Text::legacy("§aPurse: §f25,000"),
                score: Text::literal(score.to_string()),
                value: score,
            }],
        )
    }

    #[test]
    fn unchanged_sidebar_reuses_layout_and_matches_uncached_draws() {
        let font = font();
        let mut cache = SidebarLayoutCache::default();
        let expected = sidebar_draws(320, 180, contents(1), &font, 0x44000000, 0x66000000);
        let first = cache.draws(320, 180, contents(1), &font, 0x44000000, 0x66000000);
        assert_eq!(first.as_ref(), expected.as_slice());
        let first_ptr = first.as_ptr();
        let again = cache.draws(320, 180, contents(1), &font, 0x44000000, 0x66000000);
        assert_eq!(again.as_ref(), expected.as_slice());
        assert_eq!(again.as_ptr(), first_ptr);
    }

    #[test]
    fn changed_score_size_background_and_font_match_fresh_layout() {
        let font = font();
        let mut cache = SidebarLayoutCache::default();
        let _ = cache.draws(320, 180, contents(1), &font, 0x44000000, 0x66000000);
        for (w, h, score, bg) in [
            (320, 180, 500, 0x44000000),
            (640, 360, 500, 0x44000000),
            (640, 360, 500, 0x55000000),
        ] {
            let expected = sidebar_draws(w, h, contents(score), &font, bg, 0x66000000);
            assert_eq!(
                cache
                    .draws(w, h, contents(score), &font, bg, 0x66000000)
                    .as_ref(),
                expected.as_slice()
            );
        }
        font.reset_cache();
        let expected = sidebar_draws(640, 360, contents(500), &font, 0x55000000, 0x66000000);
        assert_eq!(
            cache
                .draws(640, 360, contents(500), &font, 0x55000000, 0x66000000)
                .as_ref(),
            expected.as_slice()
        );
    }

    #[test]
    fn oversized_text_uses_uncached_path() {
        let font = font();
        let mut cache = SidebarLayoutCache::default();
        let long = || (Text::literal("A".repeat(20_000)), Vec::new());
        let expected = sidebar_draws(320, 180, long(), &font, 0, 0);
        let draws = cache.draws(320, 180, long(), &font, 0, 0);
        assert!(matches!(&draws, Cow::Owned(_)));
        assert_eq!(draws.as_ref(), expected.as_slice());
    }

    #[test]
    fn animating_scoreboard_does_not_build_a_new_cache_every_frame() {
        let font = font();
        let mut cache = SidebarLayoutCache::default();
        for score in 0..30 {
            let expected = sidebar_draws(320, 180, contents(score), &font, 0, 0);
            let draws = cache.draws(320, 180, contents(score), &font, 0, 0);
            assert_eq!(draws.as_ref(), expected.as_slice());
            if score >= 3 {
                assert!(matches!(&draws, Cow::Owned(_)));
            }
        }
    }
}
