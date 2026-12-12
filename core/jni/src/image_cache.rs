//! Reuse Android bitmap sources when a terminal app replaces a Kitty image
//! with a vertically clipped copy. Ghostty still owns the actual generations.
use concertina_core::graphics::{Image, Placement};
use std::{collections::VecDeque, sync::Arc};

const MAX_BYTES: usize = 4 * 1024 * 1024;
const MAX_IMAGES: usize = 16;

#[derive(Default)]
pub(super) struct ImageCache {
    recent: VecDeque<Arc<Image>>,
    pub visible: Vec<Placement>,
}

impl ImageCache {
    // A placement can use an older bitmap only when every RGBA byte agrees.
    // A reused ID by itself says nothing about the pixels, even on a scroll.
    fn source(&mut self, image: &Arc<Image>) -> (Arc<Image>, u32) {
        if image.rgba.len() > MAX_BYTES {
            return (image.clone(), 0);
        }
        if let Some(index) = self.recent.iter().position(|old| old.id == image.id) {
            let old = self.recent.remove(index).unwrap();
            if old.width == image.width && old.height >= image.height {
                let offset = if Arc::ptr_eq(&old, image) || old.rgba.starts_with(&image.rgba) {
                    Some(0)
                } else if old.height > image.height && old.rgba.ends_with(&image.rgba) {
                    Some(old.height - image.height)
                } else {
                    None
                };
                if let Some(y) = offset {
                    self.recent.push_front(old.clone());
                    return (old, y);
                }
            }
        }
        let mut bytes =
            self.recent.iter().map(|old| old.rgba.len()).sum::<usize>() + image.rgba.len();
        while self.recent.len() >= MAX_IMAGES || bytes > MAX_BYTES {
            bytes -= self.recent.pop_back().unwrap().rgba.len();
        }
        self.recent.push_front(image.clone());
        (image.clone(), 0)
    }

    pub fn placements(&mut self, next: &[Placement]) -> Vec<Placement> {
        let mut result = next.to_vec();
        // Skip large placement sets (including Unicode placeholders). Limit
        // comparison work to once per image, even with multiple placements.
        if next.len() <= MAX_IMAGES {
            for (i, p) in result.iter_mut().enumerate() {
                if p.layer != 2
                    || next[..i].iter().any(|other| other.image.id == p.image.id)
                    || next[i + 1..]
                        .iter()
                        .any(|other| other.image.id == p.image.id)
                {
                    continue;
                }
                let (image, y) = self.source(&p.image);
                p.image = image;
                p.sy += y;
            }
        }
        result
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn image(id: u32, generation: u64, rows: &[u8]) -> Arc<Image> {
        Arc::new(Image {
            id,
            generation,
            width: 2,
            height: rows.len() as u32,
            rgba: rows.iter().flat_map(|&r| [r; 8]).collect(),
        })
    }

    #[test]
    fn compares_all_bytes_and_bounds_history() {
        let mut cache = ImageCache::default();
        let original = image(1, 1, &[1, 2, 3, 4]);
        cache.source(&original);
        let (top, y) = cache.source(&image(1, 2, &[1, 2]));
        assert!(Arc::ptr_eq(&top, &original));
        assert_eq!(y, 0);
        let (bottom, y) = cache.source(&image(1, 3, &[2, 3, 4]));
        assert!(Arc::ptr_eq(&bottom, &original));
        assert_eq!(y, 1);
        let changed = image(1, 4, &[2, 9, 4]);
        assert!(Arc::ptr_eq(&cache.source(&changed).0, &changed));
        for i in 2..30 {
            cache.source(&image(i, 1, &[1]));
        }
        assert_eq!(cache.recent.len(), MAX_IMAGES);
        assert!(!cache.recent.iter().any(|p| p.id == 1));
        for i in 30..33 {
            cache.source(&image(i, 1, &vec![0; MAX_BYTES / 16]));
        }
        assert_eq!(cache.recent.len(), 2);
    }
}
