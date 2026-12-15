// Explicit opt-in variant for virtual outputs. The display kind is the
// discriminator checked by Display::isVirtual (0 = physical).
// Its offset is independently verified against Display::getId.
.text
.globl virtual_classify
virtual_classify:
    ldr x8, [x26]
    ldur x8, [x8, #-24]
    ldr x9, [x26, x8]
    add x0, x26, x8
    ldr x9, [x9, #280]
    blr x9
    ldr s0, [x0, #1296]
    ldr x26, [x19]
    ldr s1, [x0, #1300]
    ldur w9, [x0, #-40]
    fcmp s0, s8
    fccmp s1, s8, #4, ne
    ccmp w9, #0, #0, eq
    ldp x8, x22, [x20, #16]
    csel x22, x8, x22, eq
    nop
.size virtual_classify, .-virtual_classify
