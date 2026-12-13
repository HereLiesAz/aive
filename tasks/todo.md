
## Real lens (2026-12-13)
User: recreate what a real lens does; hacks (faked highlights) later. The window is a crop; frame size may choose the focal length.
- [ ] `SpatialLens`: macro lens (60 to 105 mm by frame size, f/2.8, f/8 overview), sensor 36x24 mm, 37.5 dp per mm, 1 unit = 2 cm; thin-lens blur disc `c = f^2/(N(s1-f)) * |s2-s1|/s2`
- [ ] Camera carries `focalMm`, `tanHalf`, `density`; projection, picking, fit and screenOf use `tanHalf`, not the constant
- [ ] Vertex and optics shaders (Android, desktop, web) take `tanHalf`, `lensPx`, `maxRadius`: blur radius in px from the formula, no screen-fraction limits
- [ ] Labels blur by the same radius (dp)
- [ ] Rewrite optics tests around the formula; shader tests follow
Not run: Gradle/GPU. Highlights (bokeh gain, bloom, chroma) untouched, to be revisited as hacks.
