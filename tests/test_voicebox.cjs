const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
function musicPlayer(){
 const {ctx}=setup();const p=ctx.window.PrexMusic;
 p.queue=[{title:'A',url:'/a.mp3'},{title:'B',url:'/b.mp3'},{title:'C',url:'/c.mp3'}];p.index=1;
 p.syncEgtButton=()=>{};p.startAnimation=()=>{};p.stopAnimation=()=>{};
 p.audio.pause=()=>{p.audio.paused=true;};
 p.audio.play=async()=>{p.audio.paused=false;};
 return p;
}
test('next and previous move tracks and wrap the queue',async()=>{
 const p=musicPlayer();
 assert.equal((await p.execute({action:'next'})).title,'C');
 assert.equal((await p.execute({action:'next'})).title,'A');
 assert.equal((await p.execute({action:'previous'})).title,'C');
 assert.equal(p.audio.src,'/c.mp3');assert.equal(p.activeSession,true);
});
test('previous after five seconds selects previous track even while paused',async()=>{
 const p=musicPlayer();p.audio.currentTime=42;p.audio.paused=true;
 assert.equal((await p.execute({action:'previous'})).title,'A');
 assert.equal(p.audio.src,'/a.mp3');assert.equal(p.audio.paused,false);
});
test('track navigation with empty queue fails without playback',async()=>{
 const p=musicPlayer();p.queue=[];p.audio.play=()=>assert.fail('Empty queue played');
 assert.equal((await p.execute({action:'next'})).ok,false);
 assert.equal((await p.execute({action:'previous'})).ok,false);
});
test('late previous failure cannot stop a newer next command',async()=>{
 const p=musicPlayer();let reject;
 p.audio.play=()=>new Promise((_,r)=>reject=r);
 const old=p.execute({action:'previous'});
 p.audio.play=async()=>{p.audio.paused=false;};
 await p.execute({action:'next'});
 reject(new Error('play interrupted'));
 assert.equal((await old).ok,false);
 assert.equal(p.audio.src,'/b.mp3');assert.equal(p.audio.paused,false);assert.equal(p.activeSession,true);
});
test('automatic next handles media errors and clears EGT',async()=>{
 const p=musicPlayer();p.activeSession=true;
 p.audio.play=async()=>{throw new Error('test media error');};
 const result=await p.audio.listeners.ended();
 assert.equal(result.ok,false);assert.equal(p.activeSession,false);assert.equal(p.audio.paused,true);
});
test('vision sound starts only on a new capture and stops on cancellation',async()=>{
 const {ctx,client}=setup();let poll;let plays=0;let pauses=0;let at=1;
 ctx.Audio=class {play(){plays++;return Promise.resolve();}pause(){pauses++;}};
 ctx.setTimeout=fn=>{poll=fn;return 1;};
 ctx.fetch=async()=>({ok:true,json:async()=>({last_snapshot:{ok:true,at}})});
 const controller=new AbortController();
 const stop=await client.watchVisionCapture(controller.signal);
 assert.equal(plays,0);
 await poll();assert.equal(plays,0);
 at=2;await poll();assert.equal(plays,1);
 controller.abort();assert.ok(pauses>0);stop();
});
test('late capture cannot start sound after the response is ready',async()=>{
 const {ctx,client}=setup();let poll;let resolve;let calls=0;let plays=0;
 ctx.Audio=class {play(){plays++;return Promise.resolve();}pause(){}};
 ctx.setTimeout=fn=>{poll=fn;return 1;};
 ctx.fetch=async()=>{
  if (++calls===1)return {ok:true,json:async()=>({last_snapshot:{ok:true,at:1}})};
  return new Promise(r=>resolve=r);
 };
 const stop=await client.watchVisionCapture(new AbortController().signal);
 const pending=poll();stop();
 resolve({ok:true,json:async()=>({last_snapshot:{ok:true,at:2}})});
 await pending;assert.equal(plays,0);
});
test('stop cancels a pending music catalog and clears EGT',async()=>{
 const {ctx}=setup(); const player=ctx.window.PrexMusic;
 let resolve;let played=0;
 player.catalog=()=>new Promise(r=>resolve=r);
 player.syncEgtButton=()=>{};player.stopAnimation=()=>{};
 player.audio.pause=()=>{};player.audio.play=async()=>{played++;};
 const pending=player.execute({action:'play'});
 assert.equal(player.activeSession,true);
 await player.execute({action:'stop'});
 resolve([{url:'/track.mp3',title:'Track'}]);
 assert.equal((await pending).ok,false);
 assert.equal(played,0);assert.equal(player.activeSession,false);
});
test('pause cancels pending play without leaving EGT active',async()=>{
 const {ctx}=setup(); const player=ctx.window.PrexMusic;
 let resolve;
 player.queue=[{url:'/track.mp3',title:'Track'}];player.index=0;
 player.syncEgtButton=()=>{};player.stopAnimation=()=>{};
 player.audio.pause=()=>{};player.audio.play=()=>new Promise(r=>resolve=r);
 const pending=player.execute({action:'next'});
 await player.execute({action:'pause'});resolve();
 assert.equal((await pending).ok,false);assert.equal(player.activeSession,false);
});
function setup(){
 const label={style:{}};
 const ctx={fetch:async()=>({ok:false,headers:{get:()=>null},json:async()=>({})}),Audio:class {listeners={};addEventListener(name,fn){this.listeners[name]=fn;}},window:{setInterval(){return 1;},clearInterval(){},addEventListener(){}},document:{addEventListener(){},getElementById(){return label;}},localStorage:{getItem(){return null;}},console,AbortController,setTimeout(){return 1;},clearTimeout(){},cancelAnimationFrame(){}};
 vm.createContext(ctx);vm.runInContext(fs.readFileSync('app/static/realtime.js','utf8'),ctx);
 const client=ctx.window.PrexRealtime;
 client.setButtonState=()=>{};client.clearVoicebox=()=>{};
 client.unlockLocalAudio=async()=>{};
 return {ctx,client};
}
test('stopping during transcription prevents a late request or speech',async()=>{
 const {ctx,client}=setup();let resolve;let requests=0;
 client.recordAndTranscribeLocal=()=>new Promise(r=>resolve=r);
 ctx.fetch=async()=>{requests++;throw Error('unexpected request');};
 client.localConversationActive=true;
 const turn=client.startLMStudioTurn();await new Promise(setImmediate);
 client.stop();resolve('abre el coche');await turn;
 assert.equal(requests,0);assert.equal(client.lmHistory.length,0);
});
test('music confirmation comes from browser execution',async()=>{
 const {ctx,client}=setup();const spoken=[];
 client.recordAndTranscribeLocal=async()=> 'pon música';
 ctx.fetch=async()=>({ok:true,headers:{get:h=>/content-type/i.test(h)?'application/json':null},json:async()=>({answer:'pendiente',client_actions:[{client_action:'music',action:'play'}]})});
 ctx.window.PrexMusic.execute=async()=>({ok:true,message:'Reproduciendo Dance'});
 client.speakLocally=async text=>spoken.push(text);
 client.localConversationActive=true;await client.startLMStudioTurn();
 assert.deepEqual(spoken,['Reproduciendo Dance']);client.stop();
});
test('voice failure keeps local mode and does not start cloud',async()=>{
 const {ctx,client}=setup();
 client.recordAndTranscribeLocal=async()=> 'hola';
 ctx.fetch=async()=>({ok:true,json:async()=>({answer:'Hola'})});
 client.speakLocally=async()=>{throw Error('VoxCPM unavailable');};
 ctx.console={error(){}};client.localConversationActive=true;
 await client.startLMStudioTurn();
 assert.equal(client.localMode,true);assert.equal(client.brainMode,'lmstudio');
 assert.equal(client.localConversationActive,false);
});

test('kinect led failures are auxiliary',async()=>{
 const {ctx,client}=setup();let calls=0;
 ctx.fetch=async()=>{calls++;throw Error('kinect missing');};
 assert.doesNotThrow(()=>client.setKinectLedForState('listening'));
 await new Promise(setImmediate);
 assert.equal(calls,1);
 assert.equal(client.kinectLedMode,null);
});


test('unknown browser actions fail cleanly',async()=>{
 const {client}=setup();
 const result=await client.executeBrowserAction({client_action:'unknown'});
 assert.equal(result.ok,false);
 assert.match(result.message,/desconocida/);
});

test('malformed browser actions do not throw',async()=>{
 const {client}=setup();
 const result=await client.executeBrowserAction(null);
 assert.equal(result.ok,false);
 assert.match(result.message,/desconocida/);
});
test('EGT lights as soon as it is tapped and goes dark again if the music fails',async()=>{
 const ready=[];const classes=new Set(['inactive']);let click;let finish;
 const egt={title:'',classList:{toggle(c,on){if(on)classes.add(c);else classes.delete(c);}},addEventListener(n,fn){if(n==='click')click=fn;}};
 const ctx={Audio:class {listeners={};addEventListener(name,fn){this.listeners[name]=fn;}},window:{setInterval(){return 1;},clearInterval(){},addEventListener(){}},
  document:{addEventListener(n,fn){if(n==='DOMContentLoaded')ready.push(fn);},getElementById(id){return id==='btn-egt'?egt:null;}},
  localStorage:{getItem(){return null;}},console,AbortController,fetch:async()=>({ok:false,headers:{get:()=>null},json:async()=>({})}),setTimeout(){return 1;},clearTimeout(){},cancelAnimationFrame(){}};
 vm.createContext(ctx);vm.runInContext(fs.readFileSync('app/static/realtime.js','utf8'),ctx);
 for(const fn of ready){try{fn();}catch(_){}}
 ctx.window.PrexMusic.activeSession=false;
 ctx.window.PrexMusic.execute=()=>new Promise(r=>finish=r);
 const tap=click();
 assert.ok(classes.has('active')&&!classes.has('inactive'),'lit before the music answers');
 finish({ok:false,message:'sin red'});await tap;
 assert.ok(!classes.has('active')&&classes.has('inactive'),'dark again after the failure');
});
test('microphone meter leaves the LEDs to a button effect, and to the music unless someone speaks',()=>{
 const {ctx,client}=setup();
 assert.equal(client.microphoneMayDrawVoicebox(false,0),true);
 ctx.window.PrexVehicleEffects={ledsBusy:()=>true};
 assert.equal(client.microphoneMayDrawVoicebox(false,0),false);
 // the effect's own sound comes back through the microphone as "speech": still the effect's LEDs
 assert.equal(client.microphoneMayDrawVoicebox(true,0),false);
 ctx.window.PrexVehicleEffects={ledsBusy:()=>false};
 assert.equal(client.microphoneMayDrawVoicebox(false,0.2),false);
 assert.equal(client.microphoneMayDrawVoicebox(true,0.2),true);
 assert.equal(client.microphoneMayDrawVoicebox(false,0),true);
});

function cruiseButtons() {
 const makeButton = () => {
  const classes = new Set(), handlers = {};
  return {
   classList: {
    toggle(name, on) { if (on) classes.add(name); else classes.delete(name); },
    add(name) { classes.add(name); },
    remove(name) { classes.delete(name); },
    contains(name) { return classes.has(name); },
   },
   addEventListener(name, handler) { handlers[name] = handler; },
   click() { handlers.click(); },
  };
 };
 const buttons = { normalCruiseButton: makeButton(), autoCruiseButton: makeButton(), pursuitButton: makeButton() };
 const sounds = [], timers = new Map();
 let nextTimer = 0;
 const ctx = {
  ...buttons, window: {}, isSteeringAuto: false, isPursuitActive: false, isPlayingTurbine: true, fuelMode: 'turbina',
  console: { log() {} }, playAudio: sound => sounds.push(sound), playK1Sound() {},
  setTimeout: (callback, delay) => { timers.set(++nextTimer, { callback, delay }); return nextTimer; },
  clearTimeout: id => timers.delete(id),
 };
 const src = fs.readFileSync('app/static/script.js', 'utf8');
 const start = src.indexOf('    function renderCruiseMode()');
 const end = src.indexOf('    // =========================================================================', start);
 vm.runInNewContext(src.slice(start, end) + '\nrenderCruiseMode(); window.localSteering = updateLocalSteering;', ctx);
 const selected = () => Object.keys(buttons).filter(name => buttons[name].classList.contains('active'));
 return {
  ...buttons, selected, sounds, timers, push: ctx.window.localSteering,
  setAuto: steerAuto => ctx.window.localSteering({ steerAuto, _steerAutoAgeMs: 0 }),
 };
}

test('AUTO follows confirmed steering and returns to normal when it ends', () => {
 const mode = cruiseButtons();
 assert.deepEqual(mode.selected(), ['normalCruiseButton']);
 mode.autoCruiseButton.click();
 assert.deepEqual(mode.selected(), ['normalCruiseButton']);
 mode.setAuto(true);
 assert.deepEqual(mode.selected(), ['autoCruiseButton']);
 mode.setAuto(false);
 assert.deepEqual(mode.selected(), ['normalCruiseButton']);
});

test('AUTO preserves Pursuit and returns to it without playing the Pursuit sound again', () => {
 const mode = cruiseButtons();
 mode.pursuitButton.click();
 assert.deepEqual(mode.selected(), ['pursuitButton']);
 mode.setAuto(true);
 assert.deepEqual(mode.selected(), ['autoCruiseButton']);
 mode.setAuto(false);
 assert.deepEqual(mode.selected(), ['pursuitButton']);
 assert.deepEqual(mode.sounds, ['FXSPMopen.mp3']);
 mode.setAuto(true);
 mode.normalCruiseButton.click();
 assert.deepEqual(mode.selected(), ['autoCruiseButton']);
 mode.setAuto(false);
 assert.deepEqual(mode.selected(), ['normalCruiseButton']);
 assert.deepEqual(mode.sounds, ['FXSPMopen.mp3', 'FXSPMclose.mp3']);
});

test('the main AUTO button uses local telemetry and clears when the steering signal expires', () => {
 const mode = cruiseButtons();
 mode.push({ steerAuto: true });
 assert.deepEqual(mode.selected(), ['normalCruiseButton']);
 mode.pursuitButton.click();
 mode.push({ steerAuto: true, _steerAutoAgeMs: 1500, rpm: 900 });
 assert.deepEqual(mode.selected(), ['autoCruiseButton']);
 assert.equal(mode.timers.size, 1);
 const expiry = [...mode.timers.values()][0];
 assert.equal(expiry.delay, 500);
 expiry.callback();
 assert.deepEqual(mode.selected(), ['pursuitButton']);
 mode.push({ steerAuto: true, _steerAutoAgeMs: 2000, rpm: 1000 });
 assert.deepEqual(mode.selected(), ['pursuitButton']);
});
test('without the cloned voice the answer is written, not lost',async()=>{
 const {ctx,client}=setup();
 const box={hidden:true,textContent:'',setAttribute(){}};
 ctx.document.getElementById=id=>id==='prex-escrito'?box:null;
 ctx.fetch=async url=>{
  assert.ok(url.startsWith('/api/local-tts/status'),url);
  return {ok:true,json:async()=>({ok:false,installed:false})};
 };
 client.setButtonState=()=>{};client.setKinectLedForState=()=>{};
 await client.speakLocally('Todo en orden. La batería está al 80 %.');
 assert.equal(box.textContent,'Todo en orden. La batería está al 80 %.');assert.equal(box.hidden,false);
 clearTimeout(client.escritoTimer);
});

test('a voice cut half-way is heard up to there and then reported',async()=>{
 const {ctx,client}=setup();let empezadas=0,paradas=0,pedidas=0;
 const audio={currentTime:0,createBufferSource(){return {connect(){},start(){empezadas++;},stop(){paradas++;},addEventListener(n,f){setImmediate(f);}};}};
 client.prepareLocalPlayback=async()=>audio;client.animateVoicebox=()=>1;
 ctx.document.documentElement={dataset:{theme:'kitt'}};
 client.streamLocalSpeech=async(t,c,schedule)=>{pedidas++;schedule({duration:1});throw Error('se corta');};
 const control=new AbortController();
 await assert.rejects(client.speakLocallyStreaming(['uno','dos'],control),e=>e.message==='se corta'&&e.streamStarted===true);
 assert.deepEqual([empezadas,paradas,pedidas],[1,0,1]);
});
