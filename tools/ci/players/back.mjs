// The backend's own code on this machine: node back.mjs <port>
import fs from "fs"; import http from "http";
fs.copyFileSync("backend/worker/src/index.js","/tmp/idx.mjs");
const m=await import("/tmp/idx.mjs"); const w=m.default;
class St{constructor(){this.m=new Map()} async get(k){if(Array.isArray(k)){const r=new Map();for(const x of k)if(this.m.has(x))r.set(x,structuredClone(this.m.get(x)));return r} return structuredClone(this.m.get(k))} async put(k,v){if(typeof k==="object")for(const x in k)this.m.set(x,k[x]);else this.m.set(k,v)} async delete(k){this.m.delete(k)} async setAlarm(){}}
const ns=(C,env)=>{const o=new Map();return{idFromName:n=>n,get:n=>{if(!o.has(n))o.set(n,new C({storage:new St(),blockConcurrencyWhile:f=>f()},env()));return{fetch:(u,i)=>o.get(n).fetch(new Request(u,i))}}}};
let env; env={REPORT_LIMIT:ns(m.ReportLimit,()=>env),PLAYERS:ns(m.Players,()=>env)};
http.createServer(async(q,s)=>{const c=[];for await(const x of q)c.push(x);const r=await w.fetch(new Request("http://127.0.0.1"+q.url,{method:q.method,headers:{"cf-connecting-ip":"1.1.1.1"},body:q.method==="POST"?Buffer.concat(c):undefined}),env,{waitUntil(){}});const b=Buffer.from(await r.arrayBuffer());console.log(q.method,q.url,r.status,Buffer.concat(c).toString().slice(0,160),b.length);s.writeHead(r.status,Object.fromEntries(r.headers));s.end(b)}).listen(+process.argv[2]||8099);
