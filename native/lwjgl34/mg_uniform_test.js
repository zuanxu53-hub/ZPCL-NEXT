const assert = require("node:assert/strict");
const {exports:api}=new WebAssembly.Instance(new WebAssembly.Module(require("node:fs").readFileSync("test.wasm")));
function test(input,want,renderer="libmobileglues.so"){
 const u=new Uint8Array(api.memory.buffer);
 u.set(Buffer.from(renderer+"\0"),2048);u.set(Buffer.from(input),4096);
 assert.equal(api.run(4096,input.length,2048),+(input!==want));
 assert.equal(Buffer.from(u.slice(4096,4096+input.length)).toString(),want);
}
const s="layout(std140) uniform Fog { int UseRgss; } _uniform_instance_00_01;\nif (_uniform_instance_00_01.UseRgss == 1) {}";
test(s,s.replaceAll("_uniform_", "_zpclUbo_"));
test(s,s.replaceAll("_uniform_", "_zpclUbo_"),"/data/app/lib/arm64/libmobileglues.so");
test(s,s,"libmobilegl.so");test(s,s,"libmobileglues.so.old");
test(s+" zpclUbo",s+" zpclUbo");
for(const t of ["", "uniform vec3 fog;", "x_uniform_instance_01", "_uniform_instance_", "uniform_instance_no"]) test(t,t);
test("uniform_instance_0", "zpclUbo_instance_0");
console.log("11 checks passed");
const source=`#version 310 es
precision highp float;
layout(std140,binding=1) uniform _uniform_00_01 { int UseRgss; } _uniform_instance_00_01;
layout(location=0) out vec4 fragColor;
void main(){
 if (_uniform_instance_00_01.UseRgss==1) fragColor = vec4(1.0);
 else fragColor = vec4(0.0);
}`;
const fs=require('node:fs');
const heap=new Uint8Array(api.memory.buffer);
heap.set(Buffer.from(source),4096);heap.set(Buffer.from('libmobileglues.so\0'),2048);
assert.equal(api.run(4096,source.length,2048),1);
const result=Buffer.from(heap.slice(4096,4096+source.length)).toString();
assert(result.includes('uniform _uniform_00_01 '));assert(!result.includes('_uniform_instance_'));
fs.writeFileSync('before.frag',source);fs.writeFileSync('after.frag',result);
