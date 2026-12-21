package com.hereliesaz.geministrator.memory

/**
 * One physical memory bank as a recall reads it: a stable [identity] (the same bank is the same identity however it is reached, through a
 * workflow's lineage view or as another workflow's read-only neighbour) and the [store] to read it from.
 */
class PhysicalBank(val identity: Any, val store: MemoryStore)
