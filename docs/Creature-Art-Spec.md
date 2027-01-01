# Creature and world art: what the keeper's references show

The creatures and the world as the keeper's images show them, and where each lands in the app. The look is neurological and fungal, and the bodies are built by `rust/crates/aive-core/src/mesh` and drawn in 3D by `SpatialHiveMesh.kt`. **Where an image and this prose differ, the image wins**, and whether a body matches the references is the keeper's call.

## The agents (the creatures)

For new creatures, review the rendered silhouette from several orbit angles and compare the lighting and materials side by side with the reference plates before merging.

Translucent skin and veils are wet and iridescent. Their reflections shift with the view angle and keep a sharp glossy highlight. Opaque hair and skin markings carry clustered blacklight accents in saturated neon yellow, orange, red, green, blue, pink, purple, and teal.

A small soft body on a long thin stalk, in deep water, never a spiked or crusted ball.

- **Body.** Push the proportions far enough to distinguish the models by their silhouettes from the front, side, and rear. The first has a compact walnut shape with an uneven seam and creases. The second is a wide, flat saucer with a frilled edge. The third is an asymmetrical stack of rounded lobes with many large eyes. The fourth has a broad-bottomed onion shape, a leaning pointed crown, and two eyes. The crooked-eyestalk form has a shaggy, lopsided cap, a tall S-curved eye stalk, and a smaller eye embedded in its crown. The porous many-eyed form has an irregular rounded body, recessed eyes in several sizes, a blue-to-orange tangle of fine filaments, and a long S-curved tail. The plumed form uses the upper head of the left diptych creature, with one forward eye slightly wider than the body, a swept tuft of only orange hair rooted directly behind it, and slim, matte mint-green tissue of similar width from head to tail, with soft pink spots and a few fine hairs rooted in each raised lump, individually colored hot pink or teal. The tail joins outgoing hive tissue. The sail form has a narrow upright body, one long perforated membrane rooted at the back of the head and stretched between thick flowing strands that continue past its edge, and eyestalks of unequal height. The fan form has an asymmetrical, lobed head with a narrow central nose tube with an open bore between two chameleon-like eye turrets, a pitted lower face, and a curled tail. The two large recessed eyes have amber and teal irises. Two open trumpet horns crown the head. The sail is turquoise and copper, and the fan has an electric-blue crown and copper underside. Both carry the same wet interference sheen from the thick skin into translucent pink, violet, and cyan membranes. The skin lets branching ducts and softly lit internal sacs show through, with stronger reflections at grazing angles.
- **Light.** Strong orange light washes under the bodies. Keep yellow at the brightest points, a broad orange middle range, and deeper reds in the lit transitions and nearby shadows. Retain wet, color-shifting highlights on the translucent tissue.
- **Eyes.** Recess the lens inside a thick, wrinkled eyelid with a pointed, football-shaped opening. Keep the pupil small and the iris under twice its diameter. Add a small bright catchlight.
- **Stalk.** One long, S-curved stalk. The skin runs on from the body without a seam, flaring like a funnel where it joins, and tapers to a thread, shading teal to orange along its length. The crooked-eyestalk, porous many-eyed, plumed, sail, and fan forms join their tails to outgoing hive tissue. Their tails taper to a thread when there is no outgoing strand.
- **Hair.** Sparse, hair-thin and curling, in orange-red and cyan. It branches like capillaries, forms a crest on top or a plume swept one way, and grows as dense blue root fuzz at the stalk's base. Some have a short fringe along a cap's edge.
- **Details.** A small pink-purple horn on some. A honeycomb patch of pores on some bodies. Tiny armoured hitchhikers on a stalk.
- **Where it lands.** `rust/crates/aive-core/src/mesh/agent.rs` (`agent_body.rs`, `plumed.rs` and `parts.rs` beside it), the body, stalk, eye and hair builder. The creature's seed chooses one of nine bodies: walnut, saucer, cluster, onion, crooked-eyestalk, porous many-eyed, plumed, sail or fan. The tips of the hair lag in the shader.
  - **Pores.** About a quarter of agents (`spatialAgentHasPores(seed)`, rolled apart from the body kind and the veils) carry a patch of shallow hexagonal pores: seven in a Lean world, nineteen otherwise. The patch sits clear of the eyes and veils on the face's side of the body and is laid out on the body's own surface (so it follows the lobes and creases of the walnut and the cluster). Each pore is a dark dish with a faint pale rim. The skin is opaque, so the dish rests a hair above it rather than being cut into it: it reads as sunk within its rim, and is not a hole.
  - **Hitchhikers.** A little under a third of agents (`spatialAgentHasHitchhikers(seed)`) have two to four (five on Cinematic) riding the stalk: each a dark-teal shell of scalloped plates lying along the thread, gripped on by two small feet, with a lit rim and a cyan bead at its head. A Lean world draws none.
  - **Stalk colour.** The stalk reads teal at the body and orange at the foot. The agent builder tints the skin from the family's teal (nudged a little toward the creature's cool pop, so it differs by seed but stays a teal or blue-green; `stalk_ends`) at the funnel and the top of the stalk to an orange warmed toward its second warm pop at the foot, and hands the shader how much teal each ring keeps through the skin's third material value (`skin_material`: 0 on the body, 1 at the stalk's top, back to 0 by about the stalk's middle; on the skin it is not light). The fragment shader lets the amber under-light off by that much (`amberLet`) and lights the teal with the skin's own pigment, so the under-light that washes a belly orange does not bury a stalk's top. The body's skin carries 0 until the last tenth of its length, the neck's funnel, and the bead swellings take the stalk's colour where they sit. The links between creatures (`axon()`) run teal to orange in the vertices but are hair-thin.

## The queen (the nucleus)

A small starburst with a luminous amber core, purple-tipped rays and a soft external halo, drawn by `queen()` in `SpatialHiveMesh.kt`. It follows the workspace HUD mockups (last section), which overrule the cluster of glowing pockets in the first images.

## The mycelium (the memory)

Thin, branching hyphae, not a mesh: a few thicker trunks with fine side branches, in orange-gold on a deep purple field, beaded at the joints, with violet-pink fuzz along them and small glowing beads strung on the strands. Where it lands: `mycelium()` in `SpatialHiveMesh.kt` (orange-gold hyphae, beaded at the bends, violet-pink fuzz).

## The memory clerks (tardigrades)

A plump, six-legged gummy bear with a blunt muzzle, a head narrower than its neck, and six tapered legs ending in tiny claws. Its glossy hot-pink and hot-teal skin has slight subsurface color. Longer, densely packed near-yellow neon hairs cover its back, upper flanks, neck, and crown. The clerk is drawn by `tardigrade()`.

## The Antagonist

A black, wet, glossy, tightly ribbed worm with a ring of long, thin, forward-angled pale fangs in three rows, in mud. Where it lands: `rust/crates/aive-core/src/mesh/antagonist.rs`: near-black glossy skin, fine ribs, and three rows of forward-pointing fangs. The body is in the world only once a run records its case or a takeover.

## The water

Teal-green, with purple-blue haze in places and warm orange glows behind; heavy blur on whatever is near; large soft orange bokeh; orange sparks drifting.

## The veins (capillaries)

One vein tree for each Source, approved by the keeper from this study ("Build it like this"). In the keeper's words: "They're veins." "Think the veins visible on an eyeball." "They need to be more sparse and spread out. These look like they're leading to the creatures, rather than looking like the creatures are just in the tree at various locations."

![the vein study](references/capillaries/study.png)

- Sparse, wandering, thin and crooked. A trunk comes in from outside the world, forks a few times and ends in hairs. There is dark between the branches.
- Red, with fainter vessels beneath that are out of focus.
- The creatures sit at various places along the branches of the Source that feeds them, and the branches carry on past them. The vein is not a wire to each creature.
- The Source's name sits beside its vein where it enters, never upside down.
- Short bright pulses travel along it only while that Source feeds running work. A finished Source's vein stays, dim and still. A Source with more work has a thicker vein.

Where it lands: `rust/crates/aive-core/src/mesh/veins.rs` grows and builds the trees; `SpatialVeins.kt` decides which Sources have one, their pulses and where their names go. The layout places the creatures and the trees grow through those places: a limb passes just behind each creature its Source feeds, and a tree keeps clear of the queen and of creatures its Source does not feed. The shape comes from the Source, the workflow and where its creatures are, so it is the same each time the hive is opened; a creature added to a running swarm adds to the tree. With reduced motion there are no pulses.

## Settled with the keeper

- The eight-legged glowing body is ignored. Of the tardigrade images, the other one is the better, and it is the clerk's look.
- The glowing beads on the hyphae are background, scenery that may sit among everything else, not data.
- Spores ARE drawn, individually, when the creatures release them. The mycelium does not draw its spores, except the few blue ones, here and there, that show where the memory layer is pulling from now.
- Links between creatures are what they are in the images: thin, long, S-curved stalks that flare where they meet a body and shade from teal to orange (`axon()` in `SpatialHiveMesh.kt`).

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

**set3-02.** A glossy black, wet, deeply ribbed worm coiled on grey rock. Its open round mouth is a ring of long, thin, forward-angled pale fangs in three rows, growing smaller inward, over a black throat. There is no colour in it; only the fangs are pale.

### The mycelium

![set3-01](references/creatures/set3-01.jpg)

**set3-01.** Close view. Orange-gold hyphae with thick trunks and thinner side branches, beaded at the joints, over a deep magenta-violet field; pale pink-violet fuzz sprouts from the hyphae.

![set4-01](references/creatures/set4-01.jpg)

**set4-01.** The whole network on black. Fine orange-gold branching with one clear trunk and many thin side branches fading to violet, with glowing round beads here and there, some clustered in the lower right. This is the density and the scale to aim for.

### Neuron-creature studies, second batch (22)

Kept in `references/neurons/`, converted from PNG to WebP with the longest side at most 1600 px.

![alien-microbe-in-a-teal-neural-forest-1](references/neurons/alien-microbe-in-a-teal-neural-forest-1.webp)

**Alien microbe in a teal neural forest.** A round, translucent body with one large wet orange-ringed eye (teal pupil, cyan catchlight) and two small eyes, a frill of clear membrane at the left, and a cloud of hair-thin orange filaments each ending in a droplet. Two thin periscope eyestalks with glassy bead tips curve up from the crown. A long thin stalk spirals down-left to a second creature, with small bead swellings along it. Teal water; soft orange and violet bokeh.

![bioluminescent-aive-creature-diptych-1](references/neurons/bioluminescent-aive-creature-diptych-1.webp)

**Bioluminescent Aive creature diptych 1 (two panels, 1774 × 887).** Left: a worm-like creature on a single S-curved stalk, an orange brush of hair at one end and a red bead eye at the other, a few curling blue and orange hairs. Right: a lumpy dark blue-teal cluster with several orange-ringed eyes, blue-violet fuzz and orange hairs over its top, and one long thin tail dropping from it.

![bioluminescent-alien-creature-diptych-2](references/neurons/bioluminescent-alien-creature-diptych-2.webp)

**Bioluminescent alien creature diptych 2 (two panels, 1774 × 887).** The same two species in a second pose. Left: the S-curved stalk creature with a bushy orange plume at the top and red bead eyes, bent in two curves. Right: an orange-red lumpy cluster, more eyes, blue fuzz, a long tail that curls at the end.

![bioluminescent-alien-jelly-creature-2](references/neurons/bioluminescent-alien-jelly-creature-2.webp)

**Bioluminescent alien jelly creature 2.** A translucent pear-shaped body, violet to orange, with one big orange-ringed eye, and a periscope eye on a thick, short stalk to the left. A fine web of orange and cyan filaments hangs round it. A long, bead-studded stalk drops from the body, netted with more filaments; orange bokeh behind.

![bioluminescent-alien-jelly-entity-4](references/neurons/bioluminescent-alien-jelly-entity-4.webp)

**Bioluminescent alien jelly entity 4.** A body with a large orange eye, two small eyes and a honeycomb patch of pores, framed by two crinkled, translucent violet-pink veils like wings. Two periscope eyestalks with red bead eyes rise from the crown. Below, a glassy twisting stalk ends in a ribbon of veil. Dozens of hair-thin filaments end in dew beads.

![bioluminescent-alien-lantern-tree-4](references/neurons/bioluminescent-alien-lantern-tree-4.webp)

**Bioluminescent alien lantern tree 4.** Not a creature: a tree of lacework. A netted, many-holed trunk rises from a mat of membrane and spreads into a weeping canopy hung with teardrop lanterns that glow orange inside, on thin threads, in violet-pink iridescent membrane. Teal water behind.

![bioluminescent-alien-quadruped-1](references/neurons/bioluminescent-alien-quadruped-1.webp)

**Bioluminescent alien quadruped 1.** A glassy walking creature in profile: a long pointed snout with bristles at the mouth, overlapping translucent plates along its back like fins, an orange-lit interior, and jointed translucent legs with bulb joints and flared feet, walking over a mossy mat. Two fine antennae with bead tips.

![bioluminescent-alien-sea-organism-4](references/neurons/bioluminescent-alien-sea-organism-4.webp)

**Bioluminescent alien sea organism 4.** A round, clear bulb with an orange glowing core, joined to a body with one large orange eye and two small ones, ending in a flared trumpet mouth that blows a spray of droplets. Hair-thin filaments with beads trail from it.

![bioluminescent-alien-veil-2](references/neurons/bioluminescent-alien-veil-2.webp)

**Bioluminescent alien veil 2.** No body, no eye: a ribbon of teal and violet iridescent membrane, holed and curling, with orange glowing nodes along its veins and thin drooping tendrils ending in beads.

![bioluminescent-burrowing-alien-beast-3](references/neurons/bioluminescent-burrowing-alien-beast-3.webp)

**Bioluminescent burrowing alien beast 3.** An armoured crustacean-like animal digging into soil: a translucent segmented shell glowing orange from inside, large pale curved claws, a cluster of tube pores on its front like organ pipes, pink fine hairs, antennae tipped with beads.

![bioluminescent-coral-amoeba-3](references/neurons/bioluminescent-coral-amoeba-3.webp)

**Bioluminescent coral amoeba 3.** A body with a large orange eye, several smaller eyes and a honeycomb patch of pores, ringed by crinkled violet and teal veils. Two periscope stalks with red bead eyes. Hair-fine filaments with droplets radiate all round; a long beaded stalk twists away to the lower left.

![bioluminescent-frilled-amoeba-eyes-2](references/neurons/bioluminescent-frilled-amoeba-eyes-2.webp)

**Bioluminescent frilled amoeba eyes 2.** A saucer-shaped body with a frilled veil round its rim, a large eye and two small ones, one periscope stalk at the right with a red bead eye, and a long beaded stalk dropping from the underside. Filaments curve outward with droplets on their tips.

![bioluminescent-jelly-disc-organism-3](references/neurons/bioluminescent-jelly-disc-organism-3.webp)

**Bioluminescent jelly disc organism 3.** A flat, translucent disc with radial veins converging on an orange star-shaped centre, a ring of small orange eyes round its rim, and hair-thin tendrils with beads hanging from the edge.

![bioluminescent-serpent-in-a-dreamy-coral-field-1](references/neurons/bioluminescent-serpent-in-a-dreamy-coral-field-1.webp)

**Bioluminescent serpent in a dreamy coral field 1.** A long translucent serpent in a large S-curve, glowing orange nodes down its length, a small head at the upper right with several tiny eyes and fine hairs. Beaded coral-like creatures and orange bokeh round it.

![chatgpt-nov-30-2026-08-41-39-pm-1](references/neurons/chatgpt-nov-30-2026-08-41-39-pm-1.webp)

**Single-creature study 1 (Nov 30, 08:41:39 PM).** The cleanest model of an agent, in side view: a wet teardrop body, teal-blue on the back and glowing orange-red on the belly, one large orange-ringed eye with a cyan catchlight and a fleshy lid, a crest of long curling teal and orange hairs sweeping back, and a single long S-curved tail that tapers to a fine blue brush. Dark teal ground with soft orange and violet bokeh.

![chatgpt-nov-30-2026-08-41-41-pm-2](references/neurons/chatgpt-nov-30-2026-08-41-41-pm-2.webp)

**Single-creature study 2 (Nov 30, 08:41:41 PM).** A flat saucer with a wavy frilled rim, teal on top, glowing orange underneath, one large eye, and one periscope stalk with a red bead eye on a thin curved neck. A few curling hairs; fine fuzz along the rim; the same S-curved tail to a thread.

![chatgpt-nov-30-2026-08-41-41-pm-3](references/neurons/chatgpt-nov-30-2026-08-41-41-pm-3.webp)

**Single-creature study 3 (Nov 30, 08:41:41 PM).** A lumpy, round cluster body: one large eye and four small ones among the bumps, teal and orange gradient, a crest of curling hairs, and the S-curved tail to a blue brush.

![chatgpt-nov-30-2026-08-41-43-pm-4](references/neurons/chatgpt-nov-30-2026-08-41-43-pm-4.webp)

**Single-creature study 4 (Nov 30, 08:41:43 PM).** A pear-shaped body with a small pink-violet horn on top and two large eyes, one at each side, curling hairs, and the S-curved tail to a blue brush.

![glowing-alien-neuron-bloom-3](references/neurons/glowing-alien-neuron-bloom-3.webp)

**Glowing alien neuron bloom 3.** A flat body with frilled, translucent wings left and right, a large orange eye and a smaller one, one periscope stalk rising, and a long glassy tapering stalk below with fine filaments.

![glowing-ciliated-alien-microbe-2](references/neurons/glowing-ciliated-alien-microbe-2.webp)

**Glowing ciliated alien microbe 2.** A round, spiky, fuzzy body in violet and teal membrane, long teal cilia streaming to the left, bead-tipped filaments radiating all round, several orange-ringed eyes on its face, an orange-lit belly and a pink horn on top.

![glowing-neuron-like-aquatic-creature-4](references/neurons/glowing-neuron-like-aquatic-creature-4.webp)

**Glowing neuron-like aquatic creature 4.** A tadpole-shaped neuron: a head with one large eye and several small ones and a veil flap, then a long S-curved body thread with swellings, ending in a second small head with an eye. A periscope stalk curls at the top. Bead-tipped filaments all round.

![glowing-teal-alien-neuron-1](references/neurons/glowing-teal-alien-neuron-1.webp)

**Glowing teal alien neuron 1.** A frilled translucent veil rising from the top of a body with a large eye, several small eyes and a honeycomb patch; bead-tipped arms; a long stalk drops to a tuft of orange filaments at the foot.

**What this batch adds.**

- **Bead-tipped hair.** The hair-thin filaments end in tiny glassy droplets ("dew"), and the stalks have small bead swellings along them.
- **The simplest agent.** The four single-creature studies are the plainest statement of the anatomy: one body, one big eye, a crest of curling hair, a long S-curved tail ending in a fine brush, a red bead on a periscope stalk, a small pink-violet horn on some, an orange glow on the belly and teal on the back.
- **Veils and pores.** Several bodies carry crinkled translucent veils like wings (violet-pink, teal) and a honeycomb patch of pores. Both are built in the agent builder (`veil` in `parts.rs`; the pore patch, see Details above); each is chosen by the creature's seed, so neither is on every creature.
- **The water.** Orange bokeh, and soft violet blotches among it: the "purple haze" is these blotches, not a gradient.
- **Other kinds: not neuron characters, and not to be built.** A serpent, a walking glass quadruped, a burrowing armoured beast, a sea organism with a trumpet mouth, a jelly disc, a free veil, a lantern tree. The keeper's ruling (2026-12-04): these are not neuron characters and are never built as creatures of their own. They stay in the references only as sources of ideas for features of the neuron creatures themselves (a veil's crinkle and glowing veins, a disc's radial veins and ring of small eyes, a trumpet mouth's spray of droplets, a serpent's glowing nodes along a long body, a quadruped's jointed bulb joints, a burrower's tube pores, a lantern tree's teardrop lanterns on threads). An idea is taken into the neuron creatures only as a seed-chosen detail of the family, never as a new kind.

### What the workspace HUD mockups add (see [Keepers-Room.md](Keepers-Room.md#hud-concept-plates))

- The nucleus is a **small luminous starburst** where the links converge, about the size of one agent, not a large body. Its fine rays are bright orange and violet-pink.
- Links are **translucent glass tubes** (stalks) that flare where they meet a creature and thin to a thread between, with a soft glow along them.
- The selected agent is shown close, with long, fine red, violet and blue hair streaming behind it, a large wet orange-ringed eye, and a cluster of small glassy bulbs on its crown.
- Foreground creatures are heavily blurred, large and soft; mid-ground ones are small and sharp.

### The references show the family, not each creature

The creatures are generated, from their genomes. The references define the family they belong to (the anatomy, the materials, the light, the way they are drawn), not a single look for every individual. What varies by seed varies on purpose: iris colour (orange, red, teal or violet), body kind, hair colours, how many eyes, stalk length and bend, whether there are veils. Do not narrow generated variation to match one reference image.
