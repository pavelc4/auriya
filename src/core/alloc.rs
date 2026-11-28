//! Stack-first bump allocator built on Rust 1.100's stabilized `std::alloc::Allocator`.
//!
//! Intended for short-lived scratch `Vec` / `Box` buffers inside hot daemon loops
//! (such as `/proc/stat` and cgroup parsing) so common-case ticks avoid bionic
//! heap churn while transparently spilling to `Global` if capacity is exceeded.

use std::alloc::{AllocError, Allocator, Global, Layout};
use std::cell::{Cell, UnsafeCell};
use std::mem::MaybeUninit;
use std::ptr::NonNull;

/// Single-threaded stack-backed bump allocator with automatic fallback to [`Global`].
///
/// Individual deallocations of slices inside the inline buffer are no-ops;
/// the entire inline buffer is reclaimed when `StackAllocator` is dropped.
/// Any allocation that does not fit spills to [`Global`] and is freed normally
/// on deallocation.
pub struct StackAllocator<const N: usize> {
    data: UnsafeCell<[MaybeUninit<u8>; N]>,
    used: Cell<usize>,
}

impl<const N: usize> StackAllocator<N> {
    #[inline]
    pub const fn new() -> Self {
        Self {
            data: UnsafeCell::new([MaybeUninit::uninit(); N]),
            used: Cell::new(0),
        }
    }

    /// Bytes currently consumed from the inline stack buffer.
    #[inline]
    pub fn used_bytes(&self) -> usize {
        self.used.get()
    }

    /// Returns `true` when `ptr` points inside the inline stack buffer.
    #[inline]
    pub fn contains_ptr<T>(&self, ptr: *const T) -> bool {
        self.contains_addr(ptr.addr())
    }

    #[inline]
    fn contains_addr(&self, addr: usize) -> bool {
        let base = self.data.get().addr();
        addr >= base && addr < base + N
    }
}

impl<const N: usize> Default for StackAllocator<N> {
    fn default() -> Self {
        Self::new()
    }
}

// SAFETY:
// - `allocate` returns either a non-overlapping, properly aligned subslice of `self.data`
//   (advancing `self.used` monotonically so no two live stack allocations alias) or
//   delegates to `Global::allocate`.
// - `StackAllocator` is `!Sync` (due to `UnsafeCell` and `Cell`), preventing concurrent
//   mutation of `used` across threads.
// - `deallocate` checks pointer address bounds against `[base, base + N)`: stack-backed
//   pointers are left to drop with the allocator, while spilled pointers are forwarded
//   to `Global::deallocate` with the exact layout passed to `Global::allocate`.
unsafe impl<const N: usize> Allocator for &StackAllocator<N> {
    fn allocate(&self, layout: Layout) -> Result<NonNull<[u8]>, AllocError> {
        if layout.size() == 0 {
            return Global.allocate(layout);
        }

        let base = self.data.get().cast::<u8>();
        let used = self.used.get();
        let align_pad = base.wrapping_add(used).align_offset(layout.align());

        if align_pad != usize::MAX
            && let Some(start) = used.checked_add(align_pad)
            && let Some(end) = start.checked_add(layout.size())
            && end <= N
        {
            self.used.set(end);
            // SAFETY: `start + layout.size() == end <= N`, so `base.add(start)` stays
            // within the `N`-byte inline buffer, is non-null, and is aligned to
            // `layout.align()` by `align_offset`.
            let ptr = unsafe { NonNull::new_unchecked(base.add(start)) };
            return Ok(NonNull::slice_from_raw_parts(ptr, layout.size()));
        }

        Global.allocate(layout)
    }

    unsafe fn deallocate(&self, ptr: NonNull<u8>, layout: Layout) {
        if layout.size() == 0 {
            return;
        }
        if !self.contains_addr(ptr.addr().get()) {
            // SAFETY: `ptr` did not come from `self.data`, so it must have been
            // allocated via the `Global.allocate(layout)` fallback in `allocate`.
            unsafe { Global.deallocate(ptr, layout) };
        }
    }
}
