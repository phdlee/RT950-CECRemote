/* c2alloc.c - the radio build's heap for Codec2 (C2_EMBED): a bump allocator over a static pool, the encode scratch */
#include <stddef.h>
#include <string.h>
#ifndef C2_POOL
#define C2_POOL 12288
#endif
unsigned char c2_scr[12288] __attribute__((aligned(8)));
static unsigned char s_pool[C2_POOL] __attribute__((aligned(8)));
static size_t s_used;
size_t c2_pool_used(void) { return s_used; }
void *c2_malloc(size_t n) { n = (n + 7u) & ~(size_t)7u; if (s_used + n > sizeof s_pool) return NULL; void *p = s_pool + s_used; s_used += n; return p; }
void *c2_calloc(size_t a, size_t b) { void *p = c2_malloc(a * b); if (p) memset(p, 0, a * b); return p; }
void c2_free(void *p) { (void)p; }   /* created once, never destroyed */
