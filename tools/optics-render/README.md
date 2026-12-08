# Optics render

Draws a test world through the real depth-of-field shader (`SPATIAL_OPTICS_FRAGMENT_SHADER`, read from `SpatialHiveOptics.kt`) in headless Chromium, so the blur can be looked at without a phone.

~~~
node tools/optics-render/render.mjs out.png focus     # the world's macro lens
node tools/optics-render/render.mjs out.png memory    # the memory overview's wider focus
DEBUG=coc node tools/optics-render/render.mjs coc.png # the circle of confusion: red in front of focus, blue behind
~~~

Needs `playwright` with Chromium (software GL: `--use-angle=swiftshader`). The scene is a checkerboard plane tilted through the focal plane, two spheres at focus, and cells in front and behind. A correct lens softens it gradually from the sharp strip outward on both sides. A line where it goes from crisp to smeared is the defect this exists to catch; the scene shader here is a stand-in (flat lit), the projection and depth are the app's.
