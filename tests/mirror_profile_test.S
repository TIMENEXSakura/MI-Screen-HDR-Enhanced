// AAPCS wrapper for the isolated display-classification test.
.text
.global test_mirror
.type test_mirror,%function
test_mirror:
    stp x29, x30, [sp, #-64]!
    stp x19, x20, [sp, #16]
    stp x22, x26, [sp, #32]
    str d8, [sp, #48]
    mov x19, x0
    mov x20, x1
    mov x26, x2
    fmov s8, #-1.0
#ifdef TEST_VIRTUAL
#include "../native/hdr_virtual.S"
#else
#include "../native/hdr_mirror.S"
#endif
    ldr x8, [x19]
    cmp x26, x8
    csel x0, x22, xzr, eq
    ldr d8, [sp, #48]
    ldp x22, x26, [sp, #32]
    ldp x19, x20, [sp, #16]
    ldp x29, x30, [sp], #64
    ret
