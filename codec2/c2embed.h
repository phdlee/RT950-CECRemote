/* c2embed.h - Codec2 on the radio (C2_EMBED, force-included): no heap, no libm, no stdio.
   - malloc / calloc / free: a bump allocator over a static pool (c2_pool), created once
   - the big locals of the encode path live in one 12 KB scratch (C2_SCR(offset)): their lifetimes do not overlap the way
     they are laid out (Sw 0..4K during analysis; dft sw / nlp Fw 4..8K; the in-place FFT copy 8..12K; LSP Wn 0..2K after)
   - the FFT twiddles are const tables in flash (c2twid.c), not in RAM
   - sinf ... come from the Dock's math module (c2math.c) */
#ifndef C2EMBED_H
#define C2EMBED_H
#include <stddef.h>
#define NDEBUG 1
extern unsigned char c2_scr[12288];
#define C2_SCR(off) ((void *)(c2_scr + (off)))
void *c2_malloc(size_t n);
void *c2_calloc(size_t a, size_t b);
void c2_free(void *p);
#define malloc  c2_malloc
#define calloc  c2_calloc
#define free    c2_free
#endif
