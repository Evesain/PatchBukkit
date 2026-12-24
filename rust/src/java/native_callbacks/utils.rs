use super::CALLBACK_CONTEXT;
use crate::{
    proto::patchbukkit::common::Uuid as ProtoUuid,
    wit::{WitPlayer, to_wit_uuid},
};
use std::cell::Cell;
use std::ffi::{CStr, c_char};
use std::sync::atomic::{AtomicU32, Ordering};

static NATIVE_BRIDGE_WRITE_ACTIVE: AtomicU32 = AtomicU32::new(0);

/// Raw packets the Java pipeline handed to Pumpkin and may still see again, per player.
///
/// For clients on an older protocol, Pumpkin fires `PacketSentEvent` even for unobserved writes,
/// later and on the connection's writer task. The pipeline already processed those packets, so
/// each one is recognised by its id and payload and passed through once without a second dispatch.
static BRIDGE_RAW_WRITES: std::sync::LazyLock<
    std::sync::Mutex<std::collections::HashMap<uuid::Uuid, std::collections::VecDeque<u64>>>,
> = std::sync::LazyLock::new(Default::default);

/// Entries never re-fired (current-protocol clients) are dropped oldest first past this. It has
/// to cover the writer's whole backlog: an echo whose entry was dropped is sent a second time.
const MAX_PENDING_ECHOES: usize = 65_536;

fn echo_key(packet_id: i32, payload: &[u8]) -> u64 {
    use std::hash::{Hash, Hasher};
    let mut hasher = std::collections::hash_map::DefaultHasher::new();
    packet_id.hash(&mut hasher);
    payload.hash(&mut hasher);
    hasher.finish()
}

/// Records a framed (`VarInt` id followed by payload) packet about to be written raw.
pub(crate) fn note_bridge_raw_write(player: uuid::Uuid, framed: &[u8]) {
    let mut packet_id = 0u32;
    for (index, byte) in framed.iter().take(5).enumerate() {
        packet_id |= u32::from(byte & 0x7F) << (7 * index);
        if byte & 0x80 == 0 {
            let mut map = BRIDGE_RAW_WRITES
                .lock()
                .unwrap_or_else(std::sync::PoisonError::into_inner);
            let pending = map.entry(player).or_default();
            if pending.len() == MAX_PENDING_ECHOES {
                pending.pop_front();
            }
            pending.push_back(echo_key(packet_id as i32, &framed[index + 1..]));
            return;
        }
    }
}

/// Whether this sent packet is one the pipeline wrote itself. Consumes the record.
#[must_use]
pub(crate) fn take_bridge_raw_write(player: uuid::Uuid, packet_id: i32, payload: &[u8]) -> bool {
    let mut map = BRIDGE_RAW_WRITES
        .lock()
        .unwrap_or_else(std::sync::PoisonError::into_inner);
    let Some(pending) = map.get_mut(&player) else {
        return false;
    };
    let key = echo_key(packet_id, payload);
    pending
        .iter()
        .position(|entry| *entry == key)
        .and_then(|index| pending.remove(index))
        .is_some()
}

thread_local! {
    static ACTIVE_EVENT_PLAYER: Cell<Option<(uuid::Uuid, *const WitPlayer)>> = const { Cell::new(None) };
}

pub(crate) struct NativeBridgeWriteGuard;

impl NativeBridgeWriteGuard {
    pub(crate) fn enter() -> Self {
        NATIVE_BRIDGE_WRITE_ACTIVE.fetch_add(1, Ordering::AcqRel);
        Self
    }
}

impl Drop for NativeBridgeWriteGuard {
    fn drop(&mut self) {
        NATIVE_BRIDGE_WRITE_ACTIVE.fetch_sub(1, Ordering::AcqRel);
    }
}

/// Scopes an event-owned `&WitPlayer` on the current thread so Java callbacks fired during
/// early lifecycle events (such as `PlayerLoginEvent` / `PlayerJoinEvent`, before the player is
/// registered in `server.get_player_by_uuid`) can still resolve the player without leaking handles.
pub(crate) struct EventPlayerGuard<'a> {
    prev: Option<(uuid::Uuid, *const WitPlayer)>,
    _marker: std::marker::PhantomData<&'a WitPlayer>,
}

impl<'a> EventPlayerGuard<'a> {
    pub(crate) fn enter(uuid: uuid::Uuid, player: &'a WitPlayer) -> Self {
        let prev =
            ACTIVE_EVENT_PLAYER.with(|c| c.replace(Some((uuid, std::ptr::from_ref(player)))));
        Self {
            prev,
            _marker: std::marker::PhantomData,
        }
    }
}

impl Drop for EventPlayerGuard<'_> {
    fn drop(&mut self) {
        ACTIVE_EVENT_PLAYER.with(|c| c.set(self.prev));
    }
}

#[must_use]
pub(crate) fn is_in_native_bridge_write() -> bool {
    NATIVE_BRIDGE_WRITE_ACTIVE.load(Ordering::Acquire) > 0
}

#[must_use]
pub fn get_string(str_ptr: *const c_char) -> String {
    unsafe { CStr::from_ptr(str_ptr).to_string_lossy().into_owned() }
}

pub fn with_player_uuid<F, R>(player_uuid: uuid::Uuid, f: F) -> Option<R>
where
    F: FnOnce(&WitPlayer) -> R,
{
    let ctx = CALLBACK_CONTEXT.get()?;
    if let Some(player) = ctx.server.get_player_by_uuid(to_wit_uuid(player_uuid)) {
        return Some(f(&player));
    }

    let scoped_ptr = ACTIVE_EVENT_PLAYER.with(|c| match c.get() {
        Some((id, ptr)) if id == player_uuid => Some(ptr),
        _ => None,
    });
    scoped_ptr.map(|ptr| {
        // SAFETY: `EventPlayerGuard` guarantees `ptr` stays valid for the duration of the
        // enclosing event callback on this thread.
        f(unsafe { &*ptr })
    })
}

pub fn with_player<F, R>(proto_uuid: Option<&ProtoUuid>, f: F) -> Option<R>
where
    F: FnOnce(&WitPlayer) -> R,
{
    let uuid_str = &proto_uuid?.value;
    let player_uuid = uuid::Uuid::parse_str(uuid_str).ok()?;
    with_player_uuid(player_uuid, f)
}
