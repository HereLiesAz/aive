# Creature and world art: what the keeper's references show

Written from four sets of the keeper's images (2026-12-01), before any of it is built. The keeper's words: "the creature art, you keep getting wrong". Each line below is what the images show, then where it lands in the app. Nothing here is built until the keeper has confirmed it.

## The agents (the creatures)

A small soft body on a long thin stalk, in deep water, never a spiked or crusted ball.

- **Body.** One wet, glossy bulb, teal at the top shading to blue; soft creases and swellings, fine wrinkling in the skin. It is a pear, a saucer or cap with a frilled rim, or a lumpy cluster with several ring-lensed eye sockets on an orange body. The underside takes a warm orange-red.
- **Eyes.** Large glassy spheres seated in a fleshy lid. The iris is an orange or red ring, the pupil dark (round or slit), and a bright cyan or white catchlight sits on it. A creature has one or two large eyes, sometimes a few small ones, and sometimes thin periscope stalks ending in a red bead.
- **Stalk.** One long, S-curved stalk. The skin runs on from the body without a seam, flaring like a funnel where it joins, and tapers to a thread, shading teal to orange along its length. It ends in a thread or runs into the next creature.
- **Hair.** Sparse, hair-thin and curling, in orange-red and cyan. It branches like capillaries, forms a crest on top or a plume swept one way, and grows as dense blue root fuzz at the stalk's base. Some have a short fringe along a cap's edge.
- **Details.** A small pink-purple horn on some. Tiny armoured hitchhikers on a stalk.
- **Where it lands.** `SpatialHiveMesh.kt`: a new body, stalk, eye and hair builder replacing the lobed, rooted soma for agents; the existing seeds choose pear, saucer, cluster or twin-eye. Hair keeps the tip lag already in the shader.

## The queen (the nucleus)

A large cluster of glowing orange pockets under translucent skin, from the first sets. The references this time do not show it; it stays as built unless the keeper says otherwise.

## The mycelium (the memory)

Thin, branching hyphae, not a mesh: a few thicker trunks with fine side branches, in orange-gold on a deep purple field, beaded at the joints, with violet-pink fuzz along them and small glowing beads strung on the strands. Where it lands: `mycelium()` in `SpatialHiveMesh.kt`; the colour moves from yellow-green to orange-gold with a violet halo.

## The memory clerks (tardigrades)

Translucent, ridged, pudgy bodies with the organs showing inside (a feeding tube, an orange gut, green granules), four pairs of stubby clawed legs, bristles along the back, a blunt snout with a small bristled mouth, rim-lit in teal and orange. Where it lands: `tardigrade()` becomes a glass shell with glowing internals, using the translucent pass that exists.

## The Antagonist

A black, wet, glossy, tightly ribbed worm with a ring of long, curved, pale fangs in two rows, in mud. Where it lands: `antagonist()` in `SpatialHiveMesh.kt`: near-black glossy skin, fine ribs, a ringed maw.

## The water

Teal-green, with purple-blue haze in places and warm orange glows behind; heavy blur on whatever is near; large soft orange bokeh; orange sparks drifting.

## Settled with the keeper (2026-12-01)

- The eight-legged glowing body is ignored. Of the tardigrade images, the other one is the better, and it is the clerk's look.
- The glowing beads on the hyphae are background, scenery that may sit among everything else, not data.
- Spores ARE drawn, individually, when the creatures release them. The mycelium does not draw its spores, except the few blue ones, here and there, that show where the memory layer is pulling from now.
- Links between creatures become what they are in the images: thin, long, S-curved stalks that flare where they meet a body and shade from teal to orange.

## Reference plates

Every image the keeper sent, kept in `references/creatures/`. Where an image conflicts with the prose above, the image wins. Two were sent twice; one copy is kept.

### Agents (neuron creatures)

![set1-01](references/creatures/set1-01.webp)

**set1-01.** Close, low angle on a pear-bodied creature at upper left: teal-violet skin, one large eye with an orange-red iris ring and a cyan-green pupil, a fleshy lid, a thick funnel neck rising from its crown and flaring into a violet-pink fan. A tiny blue-green creature with a single cyan-pupilled eye hangs beside it on a curl of orange thread. At bottom left, out of focus and enormous, an orange glossy eye in a lumpy teal cluster. Hair-thin curling orange and cyan filaments trail from the crowns; round orange bokeh drifts behind in teal-green water.

![set1-02](references/creatures/set1-02.webp)

**set1-02.** A teal-blue creature with a bulb body and one big pale-iris eye, rooted in a dense orange-red splay of hair-thin filaments, on a single long curved stalk that bends down to a second creature with a similar bristly crest. Small periscope eyes on thin stems (teal, with red bead eyes) reach out around it. A small pale-orange pear-shaped creature with two red-pupilled eyes floats at right, its tail a beaded string. Large blurred orange glow low centre; a huge soft blue form at left.

![set1-03](references/creatures/set1-03.webp)

**set1-03.** Shallow depth of field: sharp small creature at centre, a round teal bulb with one amber-orange eye and a crest of fine reddish hair, tapering below to a long thin thread. Foreground left, a huge blurred one with a glowing orange-rimmed eye; orange sparks and specks fall through the dark teal water. Everything out of focus has soft round bokeh.

![set1-04](references/creatures/set1-04.webp)

**set1-04** (also sent as set2-04). A blue-teal creature with a downward-pointing beak-like snout, a pale-lilac iris eye and a small second eye, an orange-flushed belly and cheek, trailing a fine red-orange web of filaments from its crown to the creatures around it. Violet, pink and orange bokeh in the background; a huge dark-pupilled eye blurs in at bottom left.

![set1-05](references/creatures/set1-05.webp)

**set1-05** (also sent as set2-02). The clearest picture of the anatomy. Left: a saucer-shaped creature with a frilled fur-like rim, teal on top and glowing orange below, a single orange-ringed eye, and *one thin periscope eyestalk with a red bead eye* curling from its crown; its stalk tapers to a long thread. Right, a taller one: a cluster of several small socketed eyes and one large round eye in a bristly teal crown on a very long, straight, pale stalk that widens at the foot into an orange-pink frilled base. Dark teal-blue water, orange bokeh.

![set2-01](references/creatures/set2-01.webp)

**set2-01.** Three creatures joined in a chain: a large blue cluster creature with an orange-lit gape at top, a long smooth stalk (a funnel that thins to a thread, teal at the top, flushed orange) running down to a small round creature with an orange-gold eye and a tuft of red filaments, and from it a second stalk down to a green spotted creature with its own orange eye. The stalk is the link: it passes seamlessly into each body.

![set2-03](references/creatures/set2-03.webp)

**set2-03.** Two creatures, mid-ground: a small round one with a big glassy eye with a cyan-white catchlight and a bright orange-red iris ring, a fleshy red lid, and one thin periscope stalk with a red bead tipped in cyan; below it, a larger teal creature with a big red-ringed pupil. Long orange filaments stream sideways as if in a current. Hot orange-and-blue glows behind.

![set2-05](references/creatures/set2-05.webp)

**set2-05.** Twin-eyed creature at top (two large orange-ringed eyes on a dark blue bulb with fine hair at both sides) on a long, S-curved, tapering stalk; at right a smaller orange-lit one with several small eyes. Bottom, a tangle of orange-red roots splaying from a teal body. Violet-pink haze glows low in the water.

![set3-05](references/creatures/set3-05.webp)

**set3-05.** A small round blue-green creature at centre with a wide eye and a crest of wispy red-purple hair; its stalk drops to a lower creature with two red eyes and a fuzz of fine hair. At upper left a lumpy orange cluster with ring-shaped sockets. At right, a creature with a red-ringed eye in a dark teal head. Orange sparks and soft bokeh throughout.

![set4-03](references/creatures/set4-03.webp)

**set4-03.** A pear-shaped creature, pale blue on top and flushed with pink, with one huge, wet, orange-ringed eye with a blue pupil, a **small pink-purple horn** on its crown, fine orange branching filaments from its sides, and a long thin tail. Below left, a rounder teal one with a speckle of tiny cyan beads (hitchhikers or spores) clustered above it. Foreground right, an orange-red frond.

![set4-04](references/creatures/set4-04.webp)

**set4-04.** Square 1932 × 1932. Two creatures in a vertical chain: a fur-crested one on top with a cluster of ringed orange sockets, on a long thin stalk to a blue one below with two red eyes and hair-thin filaments. Orange bokeh and a turquoise haze behind.

### The jellyfish-like walker (set aside)

![set3-04](references/creatures/set3-04.jpg)

**set3-04.** A translucent, glassy teal beast on many thin legs standing in dark water, with one glowing amber eye and a mouth of pale needle teeth. This is the tardigrade image the keeper said to **ignore**; it is kept for mood only (glass, rim light), not as a model.

### The memory clerks (tardigrades)

![set3-03](references/creatures/set3-03.jpg)

**set3-03.** The better tardigrade. A plump, ridged, translucent body, rim-lit gold-orange along the back and teal underneath; short stubby legs with tiny pink claws; a small blunt head with a dark eye and a pale mouth; stiff bristles along the back; standing on a rock of turquoise and orange. Amber background, pink bokeh.

![set4-02](references/creatures/set4-02.jpg)

**set4-02.** A micrograph on black. A translucent green-teal body in segments, with the internals visible: a thin stylet and bulb at the head (orange-yellow and violet), a gut with orange-red and green granules, blue-ringed segment sacs, short blue legs with tiny claws. Used only for the inside of a clerk.

### The Antagonist

![set3-02](references/creatures/set3-02.jpg)

**set3-02.** A glossy black, wet, deeply ribbed worm coiled on grey rock. Its open round mouth is a ring of long, curved, pale fangs in two rows, growing smaller inward, over a black throat. There is no colour in it; only the fangs are pale.

### The mycelium

![set3-01](references/creatures/set3-01.jpg)

**set3-01.** Close view. Orange-gold hyphae with thick trunks and thinner side branches, beaded at the joints, over a deep magenta-violet field; pale pink-violet fuzz sprouts from the hyphae.

![set4-01](references/creatures/set4-01.jpg)

**set4-01.** The whole network on black. Fine orange-gold branching with one clear trunk and many thin side branches fading to violet, with glowing round beads here and there, some clustered in the lower right. This is the density and the scale to aim for.

### What the workspace HUD mockups add (see [Keepers-Room.md](Keepers-Room.md#hud-concept-plates))

- The nucleus is a **small luminous starburst** where the links converge, about the size of one agent, not a large body. Its fine rays are bright orange and violet-pink.
- Links are **translucent glass tubes** (stalks) that flare where they meet a creature and thin to a thread between, with a soft glow along them.
- The selected agent is shown close, with long, fine red, violet and blue hair streaming behind it, a large wet orange-ringed eye, and a cluster of small glassy bulbs on its crown.
- Foreground creatures are heavily blurred, large and soft; mid-ground ones are small and sharp.

