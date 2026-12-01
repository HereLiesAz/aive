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

The reference images themselves are kept in [references/](references/README.md).
