// Renders a test world through the real optics shader, read from SpatialHiveOptics.kt, in headless Chromium (WebGL2 is GLES 3.0, the same dialect).
//   node tools/optics-render/render.mjs [out.png] [focus|memory]      DEBUG=coc shows the circle of confusion; DEBUG=noglow drops the bloom.
// The world: a checkerboard plane tilted through the focal plane (near on the left, far on the right), two spheres at focus, cells behind and in front.
// A correct lens softens it gradually from the sharp strip outward on both sides; a line where it goes from crisp to smeared is the defect.
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const here = path.dirname(fileURLToPath(import.meta.url));
const SHARED = path.join(here, '../../shared/src/commonMain/kotlin/com/hereliesaz/geministrator');
const OUT = process.argv[2] || 'optics.png';
const MODE = process.argv[3] || 'focus';
const kt = fs.readFileSync(path.join(SHARED, 'SpatialHiveOptics.kt'), 'utf8');
const mesh = fs.readFileSync(path.join(SHARED, 'SpatialHiveMesh.kt'), 'utf8');
const consts = {};
for (const m of (kt + '\n' + mesh).matchAll(/const val (\w+)(?::\s*\w+)?\s*=\s*([-\d.]+)(f?)\b/g)) {
  let v = m[2]; if (m[3]) { if (!/[.]/.test(v)) v += '.0'; if (v.startsWith('.')) v = '0' + v; } consts[m[1]] = v;
}
function raw(name) {
  const re = new RegExp('const val ' + name + ' = """([\\s\\S]*?)"""');
  const m = kt.match(re); if (!m) throw new Error('no ' + name); return m[1];
}
function expand(s) {
  for (let i = 0; i < 4; i++) s = s.replace(/\$\{(\w+)\}/g, (_, k) => { if (k === 'SPATIAL_COC_GLSL') return raw('SPATIAL_COC_GLSL'); if (!(k in consts)) throw new Error('const ' + k); return consts[k]; });
  return s;
}
const vs = expand(raw('SPATIAL_OPTICS_VERTEX_SHADER'));
let fsrc = expand(raw('SPATIAL_OPTICS_FRAGMENT_SHADER'));
if (process.env.DEBUG === 'noglow') fsrc = fsrc.replace('resolved+=glow/max(1.,glowWeight)*.64;', '');
if (process.env.DEBUG === 'coc') fsrc = fsrc.replace('frag=vec4(resolved*vignette,1.);', 'frag=vec4(centerCoc>0.?vec3(centerCoc,0.,0.):vec3(0.,0.,-centerCoc),1.);');
const FOCAL = parseFloat(consts.SPATIAL_FOCAL_SCALE);
const aperture = MODE === 'memory' ? parseFloat(consts.SPATIAL_MEMORY_APERTURE) : parseFloat(consts.SPATIAL_FOCUS_APERTURE);
const W = 720, H = 1280;
(async () => {
  const b = await chromium.launch({ args: ['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader','--ignore-gpu-blocklist'] });
  const p = await b.newPage({ viewport: { width: W, height: H } });
  p.on('console', m => console.log('page:', m.text()));
  await p.setContent(`<body style="margin:0"><canvas id=c width=${W} height=${H}></canvas></body>`);
  const png = await p.evaluate(async ({ vs, fsrc, FOCAL, aperture, W, H, focus }) => {
    const gl = document.getElementById('c').getContext('webgl2', { antialias: false, preserveDrawingBuffer: true });
    const sh = (t, s) => { const o = gl.createShader(t); gl.shaderSource(o, s); gl.compileShader(o); if (!gl.getShaderParameter(o, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(o) + '\n' + s.split('\n').map((l,i)=>(i+1)+': '+l).join('\n')); return o; };
    const prog = (v, f) => { const p = gl.createProgram(); gl.attachShader(p, sh(gl.VERTEX_SHADER, v)); gl.attachShader(p, sh(gl.FRAGMENT_SHADER, f)); gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p)); return p; };
    // ---- scene pass (same projection as SPATIAL_VERTEX_SHADER) ----
    const scene = prog(`#version 300 es
precision highp float;
in vec3 p; in vec3 c; in vec2 loc; in float kind;
uniform vec3 eye; uniform float aspect;
out vec3 color; out vec2 l; out float k; out vec3 world;
void main(){ vec3 d=p-eye; float z=-d.z; // forward=-z
  gl_Position=vec4(d.x/(${FOCAL}*aspect),d.y/${FOCAL},1.0002*z-.20002,z); color=c; l=loc; k=kind; world=p; }`,
`#version 300 es
precision highp float;
in vec3 color; in vec2 l; in float k; in vec3 world; out vec4 frag;
void main(){
  vec3 col=color;
  if(k>1.5){ float r2=dot(l,l); if(r2>1.) discard; col*=.45+.75*sqrt(1.-r2); col+=vec3(.25)*pow(max(0.,1.-length(l-vec2(-.35,.4))*1.6),3.); }
  else if(k>.5){ float s=step(.5,fract(world.x*1.2)); float t=step(.5,fract(world.y*1.2)); col=mix(color*.35,color*1.25,abs(s-t)); }
  frag=vec4(col,1.);
}`);
    const eye = [0, 0.0, 18];
    const verts = []; // p(3) c(3) loc(2) kind(1)
    const quad = (a, b2, c, d, col, kind) => { for (const [v, loc] of [[a,[0,0]],[b2,[0,0]],[c,[0,0]],[a,[0,0]],[c,[0,0]],[d,[0,0]]]) verts.push(...v, ...col, ...loc, kind); };
    const disc = (cx, cy, cz, r, col) => { const n = 28; for (let i = 0; i < n; i++) { const a0 = i/n*6.2832, a1 = (i+1)/n*6.2832; verts.push(cx,cy,cz,...col,0,0,2, cx+r*Math.cos(a0),cy+r*Math.sin(a0),cz,...col,Math.cos(a0),Math.sin(a0),2, cx+r*Math.cos(a1),cy+r*Math.sin(a1),cz,...col,Math.cos(a1),Math.sin(a1),2); } };
    // backdrop deep wall
    quad([-60,-60,-40],[60,-60,-40],[60,60,-40],[-60,60,-40],[.05,.16,.2],0);
    // a plane tilted through the focal plane: left side near (z=+4), right side far (z=-4); stripes show where the lens lets go
    quad([-4.2,-3.2,4],[4.2,-3.2,-4],[4.2,3.2,-4],[-4.2,3.2,4],[.2,.8,.75],1);
    // the subject, at the focal plane
    disc(0,.2,0,.9,[1,.35,.2]); disc(1.4,-.8,.1,.6,[.9,.8,.2]);
    // background cells and bright lights
    const bg=[[-3,6,-6,.6,[.5,.2,1]],[3.5,5,-8,.8,[.2,.7,1]],[-4,-5,-9,.9,[1,.3,.6]],[4,-4.5,-5,.55,[.9,1,.3]],[0,8,-12,1.2,[.3,1,.6]],[-5,1.5,-14,1,[1,.6,.2]],[5.5,1,-12,.9,[.6,.4,1]],[1,-7,-10,.7,[1,1,1]],[-2,-2.6,-3.5,.35,[1,.9,.5]]];
    for (const [x,y,z,r,c] of bg) disc(x,y,z,r,c);
    // foreground cells (in front of focus)
    disc(-2.4,-3.6,8,.8,[.9,.3,.5]); disc(2.2,3.6,10,.9,[.3,.8,.9]);
    const buf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, buf); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array(verts), gl.STATIC_DRAW);
    const vao = gl.createVertexArray(); gl.bindVertexArray(vao);
    const loc = n => gl.getAttribLocation(scene, n), S = 9*4;
    for (const [n, size, off] of [['p',3,0],['c',3,12],['loc',2,24],['kind',1,32]]) { gl.enableVertexAttribArray(loc(n)); gl.vertexAttribPointer(loc(n), size, gl.FLOAT, false, S, off); }
    const mk = (id, internal, format, type, filter) => { const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, filter); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, filter === gl.NEAREST ? gl.NEAREST : gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE); gl.texImage2D(gl.TEXTURE_2D, 0, internal, W, H, 0, format, type, null); return t; };
    const colorTex = mk(0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, gl.LINEAR_MIPMAP_LINEAR);
    const depthTex = mk(1, gl.DEPTH_COMPONENT24, gl.DEPTH_COMPONENT, gl.UNSIGNED_INT, gl.NEAREST);
    const fb = gl.createFramebuffer(); gl.bindFramebuffer(gl.FRAMEBUFFER, fb);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, colorTex, 0);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.TEXTURE_2D, depthTex, 0);
    gl.viewport(0, 0, W, H); gl.enable(gl.DEPTH_TEST); gl.clearColor(0.04,0.11,0.13,1); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    gl.useProgram(scene); gl.uniform3f(gl.getUniformLocation(scene, 'eye'), ...eye); gl.uniform1f(gl.getUniformLocation(scene, 'aspect'), W / H);
    gl.drawArrays(gl.TRIANGLES, 0, verts.length / 9);
    // ---- optics pass ----
    const optics = prog(vs, fsrc);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null); gl.viewport(0, 0, W, H); gl.disable(gl.DEPTH_TEST);
    gl.useProgram(optics);
    gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, colorTex); gl.generateMipmap(gl.TEXTURE_2D); gl.uniform1i(gl.getUniformLocation(optics, 'sceneColor'), 0);
    gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, depthTex); gl.uniform1i(gl.getUniformLocation(optics, 'sceneDepth'), 1);
    gl.uniform1f(gl.getUniformLocation(optics, 'focusDepth'), focus); gl.uniform1f(gl.getUniformLocation(optics, 'aperture'), aperture);
    gl.bindVertexArray(gl.createVertexArray()); gl.drawArrays(gl.TRIANGLES, 0, 3);
    return document.getElementById('c').toDataURL('image/png');
  }, { vs, fsrc, FOCAL, aperture, W, H, focus: 18 });
  fs.writeFileSync(OUT, Buffer.from(png.split(',')[1], 'base64'));
  await b.close();
})().catch(e => { console.error(e.message.slice(0, 3000)); process.exit(1); });
