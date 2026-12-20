/* GPU-only presentation backend for the Compose spatial hive. No runtime, page navigation or bank access. */
(function (root) {
    "use strict";
    const V = p => [p.x,p.y,p.z], add = (a,b) => a.map((x,i)=>x+b[i]),
        sub = (a,b) => a.map((x,i)=>x-b[i]), mul = (a,s)=>a.map(x=>x*s),
        dot = (a,b)=>a.reduce((s,x,i)=>s+x*b[i],0),
        cross = (a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]],
        norm = a=>mul(a,1/(Math.hypot(...a)||1));
    const basis = camera => {
        const eye=V(camera.eye), f=norm(sub(V(camera.gaze),eye));
        const r=norm(cross(f,Math.abs(f[1])>.999?[0,0,1]:[0,1,0]));
        return {eye,f,r,u:cross(r,f)};
    };
    const vertexFloats=16, vertexBytes=vertexFloats*4;
    // Shared Kotlin owns the triangle stream; decode its little-endian float transport.
    function decodeMesh(encoded,stride) {
        const raw=root.atob(encoded);
        if(raw.length%(stride||vertexBytes)!==0)throw Error("Invalid spatial vertex stream");
        const bytes=Uint8Array.from(raw,c=>c.charCodeAt(0));
        const view=new DataView(bytes.buffer),out=new Float32Array(bytes.length/4);
        for(let i=0;i<out.length;i++)out[i]=view.getFloat32(i*4,true);
        return out;
    }
    // Resize-scoped color/depth attachments. Failure falls back to the existing direct 3D draw.
    function createOptics(gl,vsSource,fsSource){
        if(!vsSource||!fsSource)return null;
        let program=null,vs=null,fs=null;
        function compile(type,source){
            const shader=gl.createShader(type);
            gl.shaderSource(shader,source);gl.compileShader(shader);
            if(!gl.getShaderParameter(shader,gl.COMPILE_STATUS)){gl.deleteShader(shader);throw Error("Optics shader");}
            return shader;
        }
        try {
            vs=compile(gl.VERTEX_SHADER,vsSource);fs=compile(gl.FRAGMENT_SHADER,fsSource);
            program=gl.createProgram();gl.attachShader(program,vs);gl.attachShader(program,fs);gl.linkProgram(program);
            if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw Error("Optics link");
        }catch(e){if(program)gl.deleteProgram(program);return null;}
        finally{if(vs)gl.deleteShader(vs);if(fs)gl.deleteShader(fs);}
        const uniforms=Object.fromEntries(["sceneColor","sceneDepth","focusDepth","lensPx","maxRadius","tanHalf"].map(n=>[n,gl.getUniformLocation(program,n)]));
        let framebuffer=null,color=null,depth=null,width=0,height=0,ready=false;
        function release(){
            if(framebuffer)gl.deleteFramebuffer(framebuffer);
            if(color)gl.deleteTexture(color);
            if(depth)gl.deleteTexture(depth);
            framebuffer=color=depth=null;ready=false;
        }
        function texture(internal,format,type,filter,w,h){
            const tex=gl.createTexture();
            gl.bindTexture(gl.TEXTURE_2D,tex);
            gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,filter);
            gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MAG_FILTER,filter);
            gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_S,gl.CLAMP_TO_EDGE);
            gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_WRAP_T,gl.CLAMP_TO_EDGE);
            gl.texImage2D(gl.TEXTURE_2D,0,internal,w,h,0,format,type,null);
            return tex;
        }
        function begin(w,h){
            if(w!==width||h!==height){
                release();width=w;height=h;
                try{
                    framebuffer=gl.createFramebuffer();
                    gl.activeTexture(gl.TEXTURE0);
                    color=texture(gl.RGBA8,gl.RGBA,gl.UNSIGNED_BYTE,gl.LINEAR,w,h);
                    // The blur gathers from this chain's levels, so a wide disc stays smooth with few taps.
                    gl.texParameteri(gl.TEXTURE_2D,gl.TEXTURE_MIN_FILTER,gl.LINEAR_MIPMAP_LINEAR);
                    depth=texture(gl.DEPTH_COMPONENT24,gl.DEPTH_COMPONENT,gl.UNSIGNED_INT,gl.NEAREST,w,h);
                    gl.bindTexture(gl.TEXTURE_2D,null);
                    gl.bindFramebuffer(gl.FRAMEBUFFER,framebuffer);
                    gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.COLOR_ATTACHMENT0,gl.TEXTURE_2D,color,0);
                    gl.framebufferTexture2D(gl.FRAMEBUFFER,gl.DEPTH_ATTACHMENT,gl.TEXTURE_2D,depth,0);
                    ready=gl.checkFramebufferStatus(gl.FRAMEBUFFER)===gl.FRAMEBUFFER_COMPLETE;
                }catch(e){ready=false;}
                if(!ready)release();
            }
            gl.bindFramebuffer(gl.FRAMEBUFFER,ready?framebuffer:null);
            return ready;
        }
        function finish(focusDepth,lensPx,maxRadius,tanHalf){
            gl.bindFramebuffer(gl.FRAMEBUFFER,null);
            gl.disable(gl.DEPTH_TEST);
            gl.useProgram(program);
            gl.activeTexture(gl.TEXTURE0);gl.bindTexture(gl.TEXTURE_2D,color);gl.generateMipmap(gl.TEXTURE_2D);gl.uniform1i(uniforms.sceneColor,0);
            gl.activeTexture(gl.TEXTURE1);gl.bindTexture(gl.TEXTURE_2D,depth);gl.uniform1i(uniforms.sceneDepth,1);gl.uniform1f(uniforms.focusDepth,focusDepth);gl.uniform1f(uniforms.lensPx,lensPx);gl.uniform1f(uniforms.maxRadius,maxRadius);gl.uniform1f(uniforms.tanHalf,tanHalf);
            gl.drawArrays(gl.TRIANGLES,0,3);
            gl.bindTexture(gl.TEXTURE_2D,null);gl.activeTexture(gl.TEXTURE0);gl.bindTexture(gl.TEXTURE_2D,null);
            gl.enable(gl.DEPTH_TEST);
        }
        return {begin,finish,dispose(){release();gl.deleteProgram(program);}};
    }
    const instances=new WeakMap();
    function available(){return typeof root.WebGL2RenderingContext!=="undefined";}
    function attach(canvas,vertexSource,fragmentSource,opticsVertex,opticsFragment){
        const s={events:[],canvas,frame:null,camera:null,raf:0,cleanup:[]};instances.set(canvas,s);
        const emit=e=>{if(s.events.length<128)s.events.push(JSON.stringify(e));};
        const gl=canvas.getContext("webgl2",{alpha:false,antialias:true});
        if(!gl){emit({type:"error"});return;}
        s.gl=gl;
        try {
            function compile(type,src){const shader=gl.createShader(type);gl.shaderSource(shader,src);gl.compileShader(shader);if(!gl.getShaderParameter(shader,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(shader));return shader;}
            const vs=compile(gl.VERTEX_SHADER,vertexSource),fs=compile(gl.FRAGMENT_SHADER,fragmentSource);
            const p=gl.createProgram();gl.attachShader(p,vs);gl.attachShader(p,fs);gl.linkProgram(p);gl.deleteShader(vs);gl.deleteShader(fs);
            if(!gl.getProgramParameter(p,gl.LINK_STATUS))throw Error(gl.getProgramInfoLog(p));
            s.program=p;s.buffer=gl.createBuffer();s.vao=gl.createVertexArray();gl.bindVertexArray(s.vao);gl.bindBuffer(gl.ARRAY_BUFFER,s.buffer);
            for(const [name,size,offset] of [["p",3,0],["n",3,12],["c",3,24],["optical",4,36],["material",3,52]]){const loc=gl.getAttribLocation(p,name);gl.enableVertexAttribArray(loc);gl.vertexAttribPointer(loc,size,gl.FLOAT,false,vertexBytes,offset);}
            s.place=gl.getAttribLocation(p,"iPlace");s.segUniform=gl.getUniformLocation(p,"segmentMode");s.seg=[0,1,2,3,4,5].map(i=>gl.getAttribLocation(p,"iSeg"+i));s.instanceBuffer=gl.createBuffer();s.templates=0;s.table=[];
            s.uniforms=Object.fromEntries(["eye","forward","right","up","aspect","motionPhase","glassGain","highlight","tanHalf","lightCount","lightPosition","lightColor","offset"].map(n=>[n,gl.getUniformLocation(p,n)]));
            s.count=0;
        }catch(e){emit({type:"error"});return;}
        s.optics=createOptics(gl,opticsVertex,opticsFragment);
        const listen=(name,fn,opts)=>{canvas.addEventListener(name,fn,opts);s.cleanup.push(()=>canvas.removeEventListener(name,fn,opts));};
        let pointer=null,pinch=null;const active=new Map();
        // Two fingers: the gap between them zooms, and their centre pans; a finger left down afterwards does nothing until it is lifted.
        const gap=()=>{const [a,b]=[...active.values()];return {d:Math.hypot(a.x-b.x,a.y-b.y)||1,cx:(a.x+b.x)/2,cy:(a.y+b.y)/2};};
        listen("pointerdown",e=>{active.set(e.pointerId,{x:e.clientX,y:e.clientY});canvas.setPointerCapture(e.pointerId);canvas.focus();
            if(active.size>=2){pinch=gap();pinch.z=pinch.d;pointer=null;return;}
            pointer={id:e.pointerId,x:e.clientX,y:e.clientY,d:0,pan:e.shiftKey||e.button===1||e.button===2};});
        listen("pointermove",e=>{const t=active.get(e.pointerId);if(t){t.x=e.clientX;t.y=e.clientY;}
            if(pinch&&active.size>=2){const g=gap();if(Math.abs(g.d-pinch.z)>.5){emit({type:"zoom",x:pinch.z/g.d});pinch.z=g.d;}
                if(s.camera){const {r,u}=basis(s.camera),d=add(mul(r,-(g.cx-pinch.cx)*.012),mul(u,(g.cy-pinch.cy)*.012));emit({type:"pan",x:d[0],y:d[1],z:d[2]});}
                pinch={d:g.d,cx:g.cx,cy:g.cy,z:pinch.z};return;}
            if(!pointer||pointer.id!==e.pointerId)return;const dx=e.clientX-pointer.x,dy=e.clientY-pointer.y;pointer.x=e.clientX;pointer.y=e.clientY;pointer.d+=Math.abs(dx)+Math.abs(dy);if(pointer.d<3)return;
            if(pointer.pan&&s.camera){const {r,u}=basis(s.camera),d=add(mul(r,-dx*.012),mul(u,dy*.012));emit({type:"pan",x:d[0],y:d[1],z:d[2]});}
            else emit({type:"orbit",x:dx*.34,y:dy*.34});
        });
        listen("pointerup",e=>{active.delete(e.pointerId);if(active.size<2)pinch=null;if(!pointer||pointer.id!==e.pointerId)return;const moved=pointer.d;pointer=null;if(moved>=3||!s.camera)return;
            const rect=canvas.getBoundingClientRect();if(!rect.width||!rect.height)return;
            const x=(e.clientX-rect.left)/rect.width*2-1,y=1-(e.clientY-rect.top)/rect.height*2;
            emit({type:"tap",x,y,z:rect.width/rect.height});
        });
        listen("pointercancel",e=>{active.delete(e.pointerId);if(active.size<2)pinch=null;pointer=null;});listen("contextmenu",e=>e.preventDefault());
        listen("wheel",e=>{e.preventDefault();emit({type:"zoom",x:Math.exp(Math.max(-250,Math.min(250,e.deltaY))*.002)});},{passive:false});
        listen("keydown",e=>{const events={ArrowLeft:{type:"orbit",x:8},ArrowRight:{type:"orbit",x:-8},ArrowUp:{type:"orbit",y:8},ArrowDown:{type:"orbit",y:-8},"+":{type:"zoom",x:.88},"-":{type:"zoom",x:1.12},Escape:{type:"empty"},Tab:{type:"cycle",x:e.shiftKey?-1:1}};if(events[e.key]){e.preventDefault();emit(events[e.key]);if(e.key==='Escape')canvas.blur();}});
        listen("webglcontextlost",e=>{e.preventDefault();emit({type:"error"});});
        function draw(){
            if(instances.get(canvas)!==s)return;
            s.raf=root.requestAnimationFrame(draw);
            if(!s.camera)return;
            const ratio=Math.min(2,root.devicePixelRatio||1),w=Math.max(1,Math.round(canvas.clientWidth*ratio)),h=Math.max(1,Math.round(canvas.clientHeight*ratio));
            if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h;}
            const blurred=s.optics?.begin(w,h)===true;
            gl.viewport(0,0,w,h);gl.clearColor(.043,.188,.220,1);gl.enable(gl.DEPTH_TEST);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
            gl.useProgram(s.program);gl.bindVertexArray(s.vao);
            const {eye,f,r,u}=basis(s.camera);const hl=s.camera.highlight;gl.uniform4f(s.uniforms.highlight,hl?hl.x:0,hl?hl.y:0,hl?hl.z:0,hl?1:0);
            for(const [name,value] of [["eye",eye],["forward",f],["right",r],["up",u]])gl.uniform3fv(s.uniforms[name],value);
            gl.uniform1f(s.uniforms.aspect,w/h);gl.uniform1f(s.uniforms.tanHalf,s.tanHalf||.24);gl.uniform1f(s.uniforms.motionPhase,s.camera.motionPhase||0);
            
            // The run's own signals, drawn as soft light: none counts as none (SpatialLights.kt).
            const L=s.lights||{n:0};gl.uniform1i(s.uniforms.lightCount,L.n);
            if(L.n>0){gl.uniform4fv(s.uniforms.lightPosition,L.position);gl.uniform4fv(s.uniforms.lightColor,L.color);}
            // The world where it is, then each mover at its own place this frame: the walk is the renderer's, it re-sends nothing.
            const worldVerts=(s.world||0)/vertexFloats,glassVerts=(s.glass||0)/vertexFloats;
            gl.uniform1f(s.uniforms.glassGain,0);gl.uniform3f(s.uniforms.offset,0,0,0);
            const templates=s.templates||0,table=s.table||[];
            if(s.place>=0){gl.disableVertexAttribArray(s.place);gl.vertexAttrib4f(s.place,0,0,0,1);}
            gl.drawArrays(gl.TRIANGLES,templates,worldVerts-glassVerts-templates);
            // The far water's cells: each shape once for every place it has (SpatialInstances); the templates head the world buffer. The shapes from glassFrom on are translucent and drawn in the glass pass.
            const drawShapes=glass=>{
                if(!(s.place>=0&&table.length>0))return;
                gl.bindBuffer(gl.ARRAY_BUFFER,s.instanceBuffer);
                let base=0;
                for(let k=0;k<table.length;k+=3){
                    const shape=k/3,n=table[k+2],segment=shape>=segmentFrom,stride=segment?96:16;
                    if(((shape>=glassFrom)===glass)&&n>0){
                        if(segment&&s.segUniform&&s.seg.every(a=>a>=0)){
                            gl.uniform1f(s.segUniform,1);
                            s.seg.forEach((a,i)=>{gl.enableVertexAttribArray(a);gl.vertexAttribDivisor(a,1);gl.vertexAttribPointer(a,4,gl.FLOAT,false,stride,base+i*16);});
                            gl.drawArraysInstanced(gl.TRIANGLES,table[k],table[k+1],n);
                            s.seg.forEach(a=>{gl.vertexAttribDivisor(a,0);gl.disableVertexAttribArray(a);});
                            gl.uniform1f(s.segUniform,0);
                        }else if(!segment){
                            gl.enableVertexAttribArray(s.place);gl.vertexAttribDivisor(s.place,1);gl.vertexAttribPointer(s.place,4,gl.FLOAT,false,stride,base);
                            gl.drawArraysInstanced(gl.TRIANGLES,table[k],table[k+1],n);
                            gl.vertexAttribDivisor(s.place,0);gl.disableVertexAttribArray(s.place);
                        }
                    }
                    base+=n*stride;
                }
                gl.vertexAttrib4f(s.place,0,0,0,1);gl.bindBuffer(gl.ARRAY_BUFFER,s.buffer);
            };
            const glassFrom=s.glassFrom===undefined?table.length/3:s.glassFrom,segmentFrom=s.segmentFrom===undefined?table.length/3:s.segmentFrom;
            drawShapes(false);
            let first=worldVerts;const at=s.offsets||[];
            // The movers' counts are two halves: each mover's opaque vertices, then each mover's translucent ones.
            const mc=s.moverCounts||[],half=mc.length>>1;
            for(let i=0;i<half;i++){const n=mc[i];if(n>0&&at.length>=i*3+3){gl.uniform3f(s.uniforms.offset,at[i*3],at[i*3+1],at[i*3+2]);gl.drawArrays(gl.TRIANGLES,first,n);}first+=n;}
            gl.uniform3f(s.uniforms.offset,0,0,0);
            let moverGlass=0;for(let i=half;i<mc.length;i++)moverGlass+=mc[i];
            if(glassVerts>0||moverGlass>0||glassFrom<table.length/3){gl.enable(gl.BLEND);gl.blendFuncSeparate(gl.ONE,gl.ONE,gl.ONE,gl.ZERO);gl.depthMask(false);gl.uniform1f(s.uniforms.glassGain,s.glassGain||.34);
                if(glassVerts>0)gl.drawArrays(gl.TRIANGLES,worldVerts-glassVerts,glassVerts);
                drawShapes(true);
                for(let i=half;i<mc.length;i++){const n=mc[i],k=i-half;if(n>0&&at.length>=k*3+3){gl.uniform3f(s.uniforms.offset,at[k*3],at[k*3+1],at[k*3+2]);gl.drawArrays(gl.TRIANGLES,first,n);}first+=n;}
                gl.uniform3f(s.uniforms.offset,0,0,0);gl.uniform1f(s.uniforms.glassGain,0);gl.depthMask(true);gl.disable(gl.BLEND);}
            if(blurred)s.optics.finish(s.focusDepth,s.lensPx,s.maxRadius,s.tanHalf);
        }
        s.raf=root.requestAnimationFrame(draw);
    }
    function detach(canvas){const s=instances.get(canvas);if(!s)return;instances.delete(canvas);root.cancelAnimationFrame(s.raf);s.cleanup.forEach(fn=>fn());if(s.gl){s.optics?.dispose();s.gl.deleteBuffer(s.buffer||null);s.gl.deleteVertexArray(s.vao||null);s.gl.deleteProgram(s.program||null);}}
    // The world, with room kept after it for the movers (the memory clerks and the spores they carry), whose bodies are written apart (see movers) and whose places are set every frame (see offsets).
    function frame(canvas,encoded,reserve,glass,gain){const s=instances.get(canvas);if(!s||!s.program)return;try{const data=decodeMesh(encoded);const room=Math.max(0,reserve|0);s.gl.bindBuffer(s.gl.ARRAY_BUFFER,s.buffer);s.gl.bufferData(s.gl.ARRAY_BUFFER,(data.length+room)*4,s.gl.DYNAMIC_DRAW);s.gl.bufferSubData(s.gl.ARRAY_BUFFER,0,data);s.world=data.length;s.glass=glass|0;s.glassGain=gain||.34;s.room=room;s.count=data.length/vertexFloats;s.moverCounts=[];}catch(e){s.events.push(JSON.stringify({type:"error"}));}}
    // The far water's cells: where each is (x,y,z,size), and per shape its first vertex, vertex count and how many places it has; templates is how many vertices head the world.
    function cells(canvas,encoded,table,templates,glassFrom,segmentFrom){const s=instances.get(canvas);if(!s||!s.program)return;try{const data=encoded?decodeMesh(encoded,16):new Float32Array(0);s.gl.bindBuffer(s.gl.ARRAY_BUFFER,s.instanceBuffer);s.gl.bufferData(s.gl.ARRAY_BUFFER,Math.max(data.length,4)*4,s.gl.STATIC_DRAW);if(data.length>0)s.gl.bufferSubData(s.gl.ARRAY_BUFFER,0,data);s.gl.bindBuffer(s.gl.ARRAY_BUFFER,s.buffer);s.table=JSON.parse(table);s.templates=templates|0;s.glassFrom=glassFrom|0;s.segmentFrom=segmentFrom|0;}catch(e){s.events.push(JSON.stringify({type:"error"}));}}
    // The movers' bodies, built once at the origin and written after the world, with how many vertices each has.
    function movers(canvas,encoded,counts){const s=instances.get(canvas);if(!s||!s.program||s.world===undefined)return;try{const data=decodeMesh(encoded);if(data.length>s.room)return;s.gl.bindBuffer(s.gl.ARRAY_BUFFER,s.buffer);if(data.length>0)s.gl.bufferSubData(s.gl.ARRAY_BUFFER,s.world*4,data);s.moverCounts=JSON.parse(counts);}catch(e){s.events.push(JSON.stringify({type:"error"}));}}
    // Where each mover is this frame: three floats apiece. Cheap; sent as often as the clock moves.
    function offsets(canvas,encoded){const s=instances.get(canvas);if(!s)return;try{s.offsets=JSON.parse(encoded);}catch(e){s.offsets=[];}}
    function camera(canvas,encoded,focusDepth,lensPx,maxRadius,tanHalf){const s=instances.get(canvas);if(s){s.camera=JSON.parse(encoded);s.focusDepth=focusDepth;s.lensPx=lensPx;s.maxRadius=maxRadius;s.tanHalf=tanHalf;}}
    // Eight floats a light: its position and reach, then its colour already scaled by its strength (the desktop surface's layout).
    function lights(canvas,encoded){const s=instances.get(canvas);if(!s)return;try{
        const v=JSON.parse(encoded),n=Math.min(48,Math.floor(v.length/8)),position=new Float32Array(n*4),color=new Float32Array(n*4);
        for(let i=0;i<n;i++)for(let k=0;k<4;k++){position[i*4+k]=v[i*8+k];color[i*4+k]=v[i*8+4+k];}
        s.lights={n,position,color};
    }catch(e){s.lights={n:0};}}
    function poll(canvas){return instances.get(canvas)?.events.shift()||null;}
    root.AiveSpatialGpu={available,attach,detach,frame,cells,movers,offsets,camera,lights,poll};
    if(typeof module!=="undefined")module.exports={basis,decodeMesh,createOptics};
})(globalThis);
