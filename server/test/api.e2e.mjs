// בדיקה מקצה לקצה מול שרת מקומי ומסד זמני (REST_FORCE=off, PORT=8099). לא להריץ מול השרת האמיתי.
import assert from 'node:assert/strict';
const U='http://127.0.0.1:8099/api'; let n=0; const ok=(m)=>{n++;console.log('ok',m)};
const c=async(m,p,b,t,h={})=>{const r=await fetch(U+p,{method:m,headers:{'content-type':'application/json',...(t?{authorization:'Bearer '+t}:{}),...h},body:b===undefined?undefined:typeof b==='string'?b:JSON.stringify(b)});return{s:r.status,d:await r.json().catch(()=>({}))}};
const L=(p,ip)=>c('POST','/auth/login',{username:'admin',password:p},null,ip?{'cf-connecting-ip':ip}:{});
const A=(await L('test-pass-1')).d.token; assert(A);
let l=(await c('GET','/devices',undefined,A)).d.devices; assert.equal(l.length,1); assert.equal(l[0].approved,true); ok('existing device kept and approved after migration');
assert.equal((await c('POST','/device/status',{reported:{x:1},firewallOn:true},'oldtok')).s,200); // 3.66 client format
l=await c('GET','/devices',undefined,A); assert.equal(l.s,200); ok('43: report without info does not break list');
assert.equal((await c('POST','/auth/login',{username:'admin',password:['x']})).s,400);
const e=await c('POST','/device/enroll',{deviceOwner:'false',installId:'I1',model:'m\0x'}); assert.equal(e.s,200);
const e2=await Promise.all([1,2,3].map(()=>c('POST','/device/enroll',{deviceOwner:true,installId:'I1'}))); assert(e2.every(x=>x.d.deviceId===e.d.deviceId)); ok('21: repeated and parallel enroll give one device');
const T=(await c('POST','/device/enroll',{deviceOwner:true,installId:'I1'})).d.token, D=e.d.deviceId;
l=(await c('GET','/devices',undefined,A)).d.devices.find(x=>x.id===D); assert.equal(l.approved,false); ok('20: new device waits for approval');
await c('POST','/device/messages',{body:'hi\0there'},T); assert.equal((await c('GET','/messages',undefined,A)).d.messages.length,0);
assert.equal((await c('POST',`/devices/${D}/approve`,undefined,A)).s,200); assert.equal((await c('GET','/messages',undefined,A)).d.messages.length,1); ok('messages appear after approval, NUL handled');
await c('GET','/device/sync?applied=1',undefined,T);
const st={apps:{a:{net:true},b:{net:true}},adBlock:{enabled:false},domains:{mode:'BLOCK',blocked:['x'],allowed:[]}};
const rep=(s,v,x={})=>c('POST','/device/status',{reported:{state:s,info:[['גרסת האפליקציה','3.68']],...x},appliedVersion:v},T);
assert.equal((await rep(st,1)).d.stale,false);
assert.equal((await c('GET','/devices',undefined,A)).d.devices.find(x=>x.id===D).app_version,'3.68'); ok('19: version shown');
// 46: device reports a local block, the page still has the old state
const local=structuredClone(st); local.apps.a.net=false; await rep(local,1);
const page=structuredClone(st); page.adBlock.enabled=true;
let r=await c('PUT',`/devices/${D}/policy`,{policy:page,base:st},A); assert.equal(r.d.policy.apps.a.net,false); assert.equal(r.d.policy.adBlock.enabled,true); ok('46: page save keeps block made on device');
const v=r.d.version; assert.equal((await rep(st,1)).d.stale,true); ok('late report does not replace the picture');
// 7
assert.equal((await c('PUT','/device/policy',{policy:{}},T)).s,409); assert.equal((await c('PUT','/device/policy',{policy:{},baseVersion:1},T)).s,409); ok('7: device push refused while site change is waiting');
// two tabs in parallel
const p1=structuredClone(r.d.policy),p2=structuredClone(r.d.policy); p1.domains.blocked=['x','one']; p2.domains.blocked=['x','two'];
await Promise.all([p1,p2].map(p=>c('PUT',`/devices/${D}/policy`,{policy:p,base:r.d.policy},A)));
const g=await c('GET',`/devices/${D}`,undefined,A); assert.deepEqual([...g.d.device.policy.domains.blocked].sort(),['one','two','x']); assert.equal(g.d.device.policy_version,v+2); assert(!('install_id' in g.d.device)&&!('token' in g.d.device)); ok('two windows merge; secrets not returned');
await c('GET','/device/sync?applied='+(v+2),undefined,T); assert.equal((await c('PUT','/device/policy',{policy:g.d.device.policy,baseVersion:v+2},T)).s,200); ok('push works when in sync');
for (const [f,w] of [['פעיל חלקית. x',true],['לא פעיל עדיין',true],['פעיל (a)',false],['כבוי',false]]){await rep(st,v+3,{frpStatus:f});assert.equal((await c('GET','/devices',undefined,A)).d.devices.find(x=>x.id===D).alert_frp,w)} ok('49: alert for partial FRP');
const jwt=(await import('jsonwebtoken')).default;
assert.equal((await c('GET','/devices',undefined,jwt.sign({id:1,username:'admin'},'local-test'))).s,401); ok('47: token from before the fix is refused');
assert.equal((await c('PUT',`/devices/${D}/policy`,{policy:{a:'\0'},base:{}},A)).s,400); assert.equal((await c('PUT',`/devices/${D}/name`,{name:'\0'},A)).s,200); ok('28: bad input is 400');
let last; for(let i=0;i<21;i++) last=await L('bad','1.2.3.4'); assert.equal(last.s,429); assert.match(last.d.error,/15 דקות/); assert.equal((await L('test-pass-1','5.6.7.8')).s,200); ok('27: clear message, other address not blocked');
// רישום חוזר: המדיניות שחוזרת למכשיר היא המצב האחרון שדיווח
const T2=(await c('POST','/device/enroll',{deviceOwner:true,installId:'I1'})).d.token; const again=await c('GET','/device/sync?applied=0',undefined,T2); assert.equal(again.d.policy.apps.a.net,true); assert.deepEqual(again.d.policy.domains.blocked,['x']); ok('re-enroll returns last reported state');
console.log(n,'passed');
