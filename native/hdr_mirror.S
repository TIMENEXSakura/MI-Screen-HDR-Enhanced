// Reference register allocation for the validated display classifier.
// The original classifier uses the same getState virtual call. In the
// reviewed Display vtable its Output base adjustment is always -24.
// No brightness setters, writes to Output, or changes to other display policies.
// Name "HDR8888" (short libc++ string, length 7) denotes our 10-bit reader.
.text
.globl mirror_classify
mirror_classify:
    sub x0, x26, #24
    ldr x9, [x0]
    ldr x9, [x9, #280]
    ldr x26, [x19]
    mov x22, #0x3838383838383838
    blr x9
    ldr s0, [x0, #1296]
    ldr s1, [x0, #1300]
    ldur x9, [x0, #-240]
    movk x22, #0x480e
    movk x22, #0x5244, lsl #16
    fcmp s0, s8
    fccmp s1, s8, #4, ne
    ccmp x9, x22, #4, eq
    ldp x8, x22, [x20, #16]
    csel x22, x22, x8, eq
.size mirror_classify, .-mirror_classify
