# Adaptive resources: heavy options follow what the device needs

Status: **design, partly built**. The keeper's ruling of 2026-12-15: the app turns its resource-heavy options up and down by itself, by what the device needs.

## The rule

The keeper's own settings are ceilings. The app only turns things down from them, and back up to them when the device recovers; it never raises an option past what the keeper set, and it never turns on something the keeper left off. "Adjust to this device" (Settings > This device) switches the whole thing off, which leaves every option at what the keeper set.

## What it reads (`DeviceConditions`)

Battery percent and whether it is charging; battery saver; thermal state (normal, warm, hot, critical); memory headroom before the heap limit; whether the connection is metered. Each is optional: a platform that cannot say leaves it out, and the policy reads what it has. Memory headroom comes from every platform (`freeHeapBytes`); the rest come from a platform source set at start (`DeviceResources.source`).

## What it decides (`ResourceLevers`, from `ResourcePolicy.decide`)

One strain figure, 0 to 1, from the worst of the signals (battery saver, low battery unplugged, warm/hot/critical, low memory), then:

| Lever | Turned down by strain | Read where |
|---|---|---|
| Motion ceiling | 1 down to 0.2, multiplied into `AzphaltMotion.motionScale` | everywhere motion is drawn |
| Lean world | at 0.5 and up the world is built Lean (the keeper's Cinematic is left alone) | `SpatialHiveField` |
| Memory consolidation | pauses at 0.7 and up unless the device is plugged in and not critical | not yet read; see `SLEEP.md` |
| Embedding batch | 256 down to 48 memories per recall at 0.5 and up | not yet read |

A lever changes only after the same answer three readings running (ten seconds apart), so a flickering reading does not rebuild the world or start and stop memory work. The existing frame-time governor (`AdaptiveQuality`) stays: it reacts to what the screen is actually doing, and this adds what the device says about itself.

## Built and not built

Built: the conditions and levers, the policy, the hysteresis, the poll, the motion ceiling, the Lean cap and the switch. Android source built (`AndroidDeviceConditions`: battery, charging, battery saver, thermal status, metered connection; set at start in `MainActivity`). Desktop source built for Linux (the kernel's power-supply and thermal files) and macOS (`pmset -g batt`); Windows reads nothing yet (`DesktopDeviceConditions`). Not built: reading the consolidation and embedding levers in the memory layer, and choosing subgraph recall by bank size (with `MemoryLayerSettings.subgraphRecall` as the manual override).
Built: the conditions and levers, the policy, the hysteresis, the poll, the motion ceiling, the Lean cap and the switch. Android source built (`AndroidDeviceConditions`: battery, charging, battery saver, thermal status, metered connection; set at start in `MainActivity`). Not built: the desktop source, reading the consolidation and embedding levers in the memory layer, and choosing subgraph recall by bank size (with `MemoryLayerSettings.subgraphRecall` as the manual override).

## Motion is planned the same way (`MotionPlan`, `MotionFit`)

The motion shown is the smallest of three limits: the keeper's range, the strain ceiling above, and what the frames can afford. A frame costs a base plus motion times a cost; the cost is read from frames measured at full and at half motion (a default of 8 ms until both exist), the base is what was measured less the motion in it, and the plan is the most motion whose predicted frame time fits the budget: 22 ms, or 33 ms in battery saver. When the base alone is over budget no motion fits and the world holds still, which also stops it redrawing every frame. A step down is made at once; a step up needs four steady two-second windows and a change of at least 0.15, so motion does not flicker.
