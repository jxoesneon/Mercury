# Core Mathematical & Algorithmic Invariants

Every invariant below is verified by `kotest-property` generators in its owning pure-Kotlin module:

1. **Index Partition Completeness (`@MER-IDX-01`):** For any finite list of non-hidden `AppEntry` items, the union of all alphabetical buckets equals the exact visible input set with zero duplicates and zero dropped items.
2. **Wave Geometry Boundedness & Finiteness (`@MER-PHY-01`):** For any viewport height `H > 0`, pointer `y in [0, H]`, and item center `itemY in [0, H]`, `displacement(itemY, y)` is finite (`!isNaN() && !isInfinite()`), bounded in `[0f, maxDisplacementPx]`, achieves its maximum at `itemY == y`, and decays monotonically with `|itemY - y|`.
3. **Touch-to-Index Monotonicity (`@MER-PHY-01`):** For `0 <= y1 <= y2 <= H` and non-empty section list `S`, `indexForY(y1) <= indexForY(y2)` and `indexForY(y) in 0 until S.size`.
4. **Haptic Debounce Floor (`@MER-PHY-02`):** No two emitted scrub ticks occur with `deltaMs < minDebounceMs` (default 50 ms) unless elevated to a section-snap event.
5. **Search Ranking Monotonicity (`@MER-SRCH-01`):** For any non-empty query `q` and candidate label `L`, an exact case-folded match scores >= a prefix match >= a subsequence fuzzy match > non-match (`0`).
6. **Notification Lockdown Purge (`@MER-NOTIF-02`):** After `onLockdown()`, `activeNotifications` and `pendingDigest` are strictly empty.
7. **Backup Round-Trip Bijection (`@MER-BKP-01`):** For any valid `MercuryBackupV1`, `decode(encode(b)) == b`.
