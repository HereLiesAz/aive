# Adaptive resources: heavy options follow what the device needs

The app turns its resource-heavy options up and down by itself, by what the device needs (`ResourceGovernor.kt`).

## The rule

The keeper's own settings are ceilings. The app only turns things down from them, and back up to them when the device recovers. It never raises an option past what the keeper set, and never turns on something the keeper left off. "Adjust to this device" (Settings > This device > Appearance) switches the whole thing off.

## What it reads (`DeviceConditions`)

Battery percent and whether it is charging; battery saver; thermal state (normal, warm, hot, critical); memory headroom before the heap limit; whether the connection is metered. Each is optional, and the policy reads what it has. Memory headroom comes from every platform (`freeHeapBytes`). The rest come from `DeviceResources.source`:

- **Android** (`AndroidDeviceConditions`): battery, charging, battery saver, thermal status, metered connection.
- **Desktop** (`DesktopDeviceConditions`): Linux, the kernel's power-supply and thermal files; macOS, `pmset -g batt`; Windows, `Win32_Battery` at most once a minute, with no temperature or battery saver.

## What it decides (`ResourceLevers`, from `ResourcePolicy.decide`)

One strain figure, 0 to 1, from the worst of the signals, then:

| Lever | Turned down by strain | Read where |
|---|---|---|
| Motion ceiling | 1 down to 0.2, multiplied into `AzphaltMotion.motionScale` | everywhere motion is drawn |
| Lean world | at 0.5 and up the world is built Lean (the keeper's Cinematic is left alone) | `SpatialHiveField` |
| Memory consolidation | pauses at 0.7 and up unless the device is plugged in, and always at a critical temperature | `MemoryLayerController`, `App`; see [`SLEEP.md`](SLEEP.md) |
| Embedding batch | at 0.5 and up one recall embeds at most 48 memories (otherwise all that lack a vector, 256 a call) | `NativeBackedMemoryTool` |

A lever changes only after the same answer three readings running, ten seconds apart, so a flickering reading does not rebuild the world or start and stop memory work. The frame-time governor (`AdaptiveQuality`) is separate: it reacts to what the screen is doing, and this adds what the device says about itself.

## Motion (`MotionPlan`, `MotionFit`)

The motion shown is the smallest of three limits: the keeper's range, the strain ceiling above, and what the frames can afford. A frame costs a base plus motion times a cost. The cost is read from frames measured at full and at half motion (8 ms until both exist), the base is what was measured less the motion in it, and the plan is the most motion whose predicted frame time fits the budget: 22 ms, or 33 ms in battery saver. When the base alone is over budget the world holds still, which also stops it redrawing every frame. A step down is made at once; a step up needs four steady two-second windows and a change of at least 0.15.
