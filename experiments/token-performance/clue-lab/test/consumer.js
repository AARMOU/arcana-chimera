"use strict";
const Clues=require("../src/menu.js"),assert=require("node:assert/strict");
const fix=require("../results/fixtures.json"),stats=require("../results/measurements.json");
const menu=new Clues(fix.plain,1);
assert.equal(Buffer.byteLength(JSON.stringify(menu.data)),stats[0].afterBytes);
const old=menu.pick(250), neighbor=menu.pick(251);
assert.deepEqual(old.action,{type:"ActivateAbility",playerId:"offline-you",sourceId:"f250",abilityId:"sa84250"});
for(const [key,v] of [["abilityId","sa84251"],["sourceId","f251"],["playerId","next-seat"],["type","CastSpell"]]){
  assert.throws(()=>menu.take({...old,action:{...old.action,[key]:v}}),/Wrong/);
}
menu.take(old);
assert.deepEqual(menu.data,fix.removed);
assert.equal(JSON.stringify(menu.data),JSON.stringify(fix.removed));
assert.equal(menu.pick(250),null);
assert.throws(()=>menu.take(old),/earlier/);
assert.throws(()=>menu.take(neighbor),/earlier/);
assert.equal(menu.pick(251).action.abilityId,"sa84251");
const locked=new Clues(fix.locked,1);
assert.throws(()=>locked.take(locked.pick(43)),/mana/);assert.equal(locked.size,500);
const huge=JSON.parse(JSON.stringify(fix.plain));
huge.clueGroups[0].count=huge.clueGroups[0].runs[0][3]=6734898;
const big=new Clues(huge,1);
big.take(big.pick(3367449));assert.equal(big.size,6734897);
assert.equal(big.rows[0].runs.length,2);
assert.equal(big.pick(3367449),null);assert.equal(big.pick(6734898).action.abilityId,"sa6818898");
let seed=163;
function pick(n){seed=(Math.imul(1664525,seed)+1013904223)>>>0;return Math.floor(seed/4294967296*n);}
let checks=0;
for(const mode of ["plain","mixed"]){
  const flat=mode==="plain"?Array.from({length:500},(_,i)=>[i+1,84001+i]):
         [[3,50],[5,62],[6,63],[10,73],[12,85],[13,86],[33,211],[40,98]];
  const deal=new Clues(fix[mode],5);
  while(flat.length){
    assert.equal(deal.size,flat.length);
    for(let i=0;i<flat.length;i++){
      const [src,act]=flat[i], p=deal.pick(src);
      assert.equal(p.slot,i+1);assert.equal(p.action.sourceId,"f"+src);
      assert.equal(p.action.abilityId,"sa"+act);checks++;
    }
    const id=flat.splice(pick(flat.length),1)[0][0];
    deal.take(deal.pick(id));assert.equal(deal.pick(id),null);
  }
  assert.equal(deal.size,0);assert.equal(deal.data.legalActions.length,1);
}
console.log("PASS | "+checks+" source, ability and slot checks during two complete menu drains");
console.log("PASS | Java fixture after #250 matches client exactly, disabled, stale, wrong-seat and cross-pair cases rejected");
console.log("PASS | compact 6,734,898-entry synthetic input, one middle removal, final ID still routable");
