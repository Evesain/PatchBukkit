//! Who each connected player is, so that packet events do not ask the host every time.
//!
//! Each question is a host call costing two thread hand-offs, and packets arrive by the hundred.
//! An entry is replaced when the player logs in, joins, changes world or respawns, dropped when
//! they leave or the bridge changes their operator status, and read again after [`TTL`] in case
//! the server changed something without telling the bridge (Pumpkin's own `/op`, for one).

use std::collections::HashMap;
use std::sync::{LazyLock, Mutex, PoisonError};
use std::time::{Duration, Instant};

use super::handler::PlayerMeta;

const TTL: Duration = Duration::from_secs(1);

static CACHE: LazyLock<Mutex<Cache<PlayerMeta>>> = LazyLock::new(Default::default);

struct Cache<V> {
    entries: HashMap<uuid::Uuid, (Instant, V)>,
    /// Counts `forget` calls, so an answer read before one is not stored after it.
    forgotten: u64,
}

impl<V> Default for Cache<V> {
    fn default() -> Self {
        Self {
            entries: HashMap::new(),
            forgotten: 0,
        }
    }
}

impl<V: Clone> Cache<V> {
    fn get(&self, id: uuid::Uuid, now: Instant) -> Option<V> {
        self.entries
            .get(&id)
            .filter(|(read_at, _)| now.saturating_duration_since(*read_at) < TTL)
            .map(|(_, value)| value.clone())
    }

    fn put(&mut self, id: uuid::Uuid, now: Instant, forgotten: u64, value: V) {
        if forgotten == self.forgotten {
            self.entries.insert(id, (now, value));
        }
    }

    fn forget(&mut self, id: uuid::Uuid) {
        self.forgotten += 1;
        self.entries.remove(&id);
    }
}

fn get_or_read<V: Clone>(cache: &Mutex<Cache<V>>, id: uuid::Uuid, read: impl FnOnce() -> V) -> V {
    let now = Instant::now();
    let forgotten = {
        let cache = cache.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some(value) = cache.get(id, now) {
            return value;
        }
        cache.forgotten
    };
    // Not held across `read`: host calls block.
    let value = read();
    cache
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
        .put(id, now, forgotten, value.clone());
    value
}

pub(crate) fn get_or_read_player(id: uuid::Uuid, read: impl FnOnce() -> PlayerMeta) -> PlayerMeta {
    get_or_read(&CACHE, id, read)
}

pub(crate) fn forget(id: uuid::Uuid) {
    CACHE
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
        .forget(id);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn answers_from_the_cache_until_forgotten() {
        let cache = Mutex::new(Cache::default());
        let id = uuid::Uuid::from_u128(1);
        assert_eq!(get_or_read(&cache, id, || 1), 1);
        assert_eq!(get_or_read(&cache, id, || 2), 1);
        cache.lock().unwrap().forget(id);
        assert_eq!(get_or_read(&cache, id, || 3), 3);
    }

    #[test]
    fn expires_after_the_ttl() {
        let mut cache = Cache::default();
        let id = uuid::Uuid::from_u128(1);
        let start = Instant::now();
        cache.put(id, start, 0, 1);
        assert_eq!(cache.get(id, start), Some(1));
        assert_eq!(cache.get(id, start + TTL), None);
    }

    #[test]
    fn does_not_keep_an_answer_read_before_a_forget() {
        let cache = Mutex::new(Cache::default());
        let id = uuid::Uuid::from_u128(1);
        let read = get_or_read(&cache, id, || {
            cache.lock().unwrap().forget(id);
            1
        });
        assert_eq!(read, 1);
        assert_eq!(get_or_read(&cache, id, || 2), 2);
    }
}
