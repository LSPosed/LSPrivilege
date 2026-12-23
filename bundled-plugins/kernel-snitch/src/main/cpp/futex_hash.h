// SPDX-License-Identifier: MIT
// Copyright (c) 2024-2026 Lukas Maar
// Fixed upstream: lukasmaar/kernelsnitch@3464f1e136f9ddbc342cb928ed73e51a8e998546
//
// NOTE: This file embeds jhash.h from the Linux kernel (see attribution
// block below). The jhash portions retain their original licensing terms.
#ifndef GLKS_FUTEX_HASH_H
#define GLKS_FUTEX_HASH_H

#include <errno.h>
#include <stddef.h>
#include <stdint.h>

typedef uint32_t glks_u32;

static inline glks_u32 glks_rol32(glks_u32 word, unsigned int shift) {
    return (word << (shift & 31U)) | (word >> ((0U - shift) & 31U));
}

/* jhash.h: Jenkins hash support.
 *
 * Copyright (C) 2006. Bob Jenkins (bob_jenkins@burtleburtle.net)
 *
 * https://burtleburtle.net/bob/hash/
 *
 * These are the credits from Bob's sources:
 *
 * lookup3.c, by Bob Jenkins, May 2006, Public Domain.
 *
 * These are functions for producing 32-bit hashes for hash table lookup.
 * hashword(), hashlittle(), hashlittle2(), hashbig(), mix(), and final()
 * are externally useful functions. Routines to test the hash are included
 * if SELF_TEST is defined. You can use this free for any purpose. It's in
 * the public domain. It has no warranty.
 *
 * Copyright (C) 2009-2010 Jozsef Kadlecsik (kadlec@blackhole.kfki.hu)
 *
 * I've modified Bob's hash to be useful in the Linux kernel, and
 * any bugs present are my fault.
 * Jozsef
 */
#define GLKS_JHASH_INITVAL 0xdeadbeefU
#define GLKS_JHASH_MIX(a, b, c) do { \
    (a) -= (c); (a) ^= glks_rol32((c), 4);  (c) += (b); \
    (b) -= (a); (b) ^= glks_rol32((a), 6);  (a) += (c); \
    (c) -= (b); (c) ^= glks_rol32((b), 8);  (b) += (a); \
    (a) -= (c); (a) ^= glks_rol32((c), 16); (c) += (b); \
    (b) -= (a); (b) ^= glks_rol32((a), 19); (a) += (c); \
    (c) -= (b); (c) ^= glks_rol32((b), 4);  (b) += (a); \
} while (0)
#define GLKS_JHASH_FINAL(a, b, c) do { \
    (c) ^= (b); (c) -= glks_rol32((b), 14); \
    (a) ^= (c); (a) -= glks_rol32((c), 11); \
    (b) ^= (a); (b) -= glks_rol32((a), 25); \
    (c) ^= (b); (c) -= glks_rol32((b), 16); \
    (a) ^= (c); (a) -= glks_rol32((c), 4);  \
    (b) ^= (a); (b) -= glks_rol32((a), 14); \
    (c) ^= (b); (c) -= glks_rol32((b), 24); \
} while (0)

static inline glks_u32 glks_jhash2(const glks_u32 *key, glks_u32 length, glks_u32 initval) {
    glks_u32 a = GLKS_JHASH_INITVAL + (length << 2U) + initval;
    glks_u32 b = a;
    glks_u32 c = a;
    while (length > 3U) {
        a += key[0];
        b += key[1];
        c += key[2];
        GLKS_JHASH_MIX(a, b, c);
        length -= 3U;
        key += 3;
    }
    switch (length) {
        case 3: c += key[2]; /* fall through */
        case 2: b += key[1]; /* fall through */
        case 1: a += key[0]; GLKS_JHASH_FINAL(a, b, c); break;
        default: break;
    }
    return c;
}

typedef union glks_futex_key {
    struct {
        uint64_t i_seq;
        unsigned long pgoff;
        uint32_t offset;
    } shared;
    struct {
        union {
            void *mm;
            uint64_t raw_mm;
        } owner;
        unsigned long address;
        uint32_t offset;
    } private_key;
    struct {
        uint64_t ptr;
        unsigned long word;
        uint32_t offset;
    } both;
} glks_futex_key;

static inline size_t glks_futex_table_size_for(size_t possible_cpu_count) {
    size_t requested = (possible_cpu_count ? possible_cpu_count : 1U) * 256U;
    size_t rounded = 1U;
    while (rounded < requested && rounded <= SIZE_MAX / 2U) rounded <<= 1U;
    return rounded;
}

static inline uint32_t glks_futex_bucket(size_t address, size_t mm, uint32_t table_size) {
    glks_futex_key key = {0};
    key.private_key.owner.mm = (void *)mm;
    key.private_key.address = address & ~(size_t)0xfffU;
    key.private_key.offset = (uint32_t)(address & 0xfffU);
    uint32_t hash = glks_jhash2(
        (const uint32_t *)&key,
        (uint32_t)(offsetof(glks_futex_key, both.offset) / sizeof(uint32_t)),
        key.both.offset
    );
    return hash & (table_size - 1U);
}

#endif
