use auriya::core::alloc::StackAllocator;

#[test]
fn stack_allocations_stay_inline_and_aligned() {
    let scratch = StackAllocator::<256>::new();
    let mut v: Vec<u64, _> = Vec::with_capacity_in(8, &scratch);
    for i in 0..8u64 {
        v.push(i * 10);
    }
    assert_eq!(v.as_ptr().addr() % align_of::<u64>(), 0);
    assert!(scratch.contains_ptr(v.as_ptr()));
    assert!(scratch.used_bytes() >= 64);
    assert_eq!(v, [0, 10, 20, 30, 40, 50, 60, 70]);
}

#[test]
fn overflow_spills_transparently_to_global_allocator() {
    let scratch = StackAllocator::<64>::new();
    let mut v: Vec<u64, _> = Vec::with_capacity_in(4, &scratch);
    assert!(scratch.contains_ptr(v.as_ptr()));

    for i in 0..64u64 {
        v.push(i);
    }
    assert!(!scratch.contains_ptr(v.as_ptr()));
    assert_eq!(v.len(), 64);
    assert_eq!(v[63], 63);
}

#[test]
fn mixed_alignment_box_and_vec_do_not_overlap() {
    let scratch = StackAllocator::<256>::new();
    let b1 = Box::new_in(0xAAu8, &scratch);
    let mut v: Vec<u64, _> = Vec::with_capacity_in(4, &scratch);
    v.extend_from_slice(&[1, 2, 3, 4]);
    let b2 = Box::new_in(0xBBu8, &scratch);

    assert_eq!(*b1, 0xAA);
    assert_eq!(*b2, 0xBB);
    assert_eq!(&*v, &[1, 2, 3, 4]);
}
