"use strict";
const assert=require("node:assert/strict");
const {spawnSync}=require("node:child_process");
const TokenLab=require("./model.js");
let seed=163;
function pick(n){seed=(Math.imul(seed,1664525)+1013904223)>>>0;return Math.floor(seed/4294967296*n);}
const ops=[],outputs=[];
let lab,ref,invalid=0,referenceChecks=0;
function command(op,n,oracle=true,expectedFailure=false){
  const before=lab?.snapshot();
  ops.push(op+(n!==undefined?" "+n:""));
  let failed=false;
  try{
    if(op.startsWith("CAT") || op==="CLUE") lab=new TokenLab(op,n);
    else if(op==="turn") lab.newTurn();
    else lab[op](n);
  }catch(e){failed=true;}
  assert.equal(failed,expectedFailure,ops[ops.length-1]);
  if(failed){assert.equal(lab.snapshot(),before); invalid++;}
  outputs.push((failed?"!":"")+lab.snapshot());
  if(!oracle) return;
  // Independent baseline. One object per token, one entry at a time on small boards.
  if(!failed){
    if(op.startsWith("CAT") || op==="CLUE") ref={scene:op,turn:1,items:[],due:0,done:0,drawOn:0};
    if(op==="enter" || op===ref.scene){
      for(let j=0;j<Number(n);j++){
        ref.items.push({birth:ref.scene==="CLUE"?0:ref.turn,tap:false,dead:false});
        if(ref.scene==="CAT_YOU") ref.due++;
        if(ref.scene==="CAT_BAYLEN" && ref.drawOn!==ref.turn){ref.due++;ref.drawOn=ref.turn;}
      }
    }else if(op==="turn") ref.turn++;
    else if(op==="resolve"){ref.due-=Number(n);ref.done+=Number(n);}
    else if(op==="choose"){
      let card=ref.items[Number(n)-1];
      assert.ok(card && !card.dead);
      if(ref.scene==="CLUE"){card.dead=true;ref.done++;}
      else card.tap=!card.tap;
    }
  }
  const active=ref.items.filter(c=>!c.dead).length;
  assert.deepEqual([lab.live,lab.issued,lab.pending,lab.resolved,lab.talentUsed,lab.turn],
    [BigInt(active),BigInt(ref.items.length),BigInt(ref.due),BigInt(ref.done),ref.drawOn===ref.turn,ref.turn]);
  const piles=new Map();
  ref.items.forEach((c,i)=>{
    const r=lab.find(BigInt(i+1));
    if(c.dead){assert.equal(r,undefined);return;}
    assert.ok(r);assert.equal(r.tapped,c.tap);assert.equal(r.fresh,c.birth===ref.turn);
    const k=(c.tap?"T":"U")+(c.birth===ref.turn?"F":"O");
    piles.set(k,(piles.get(k)||0n)+1n);
  });
  assert.deepEqual(lab.piles(),piles);
  let last;
  for(const r of lab.ranges){
    assert.ok(1n<=r.lo && r.lo<=r.hi && r.hi<=lab.issued);
    if(last){assert.ok(last.hi<r.lo);assert.ok(r.lo>last.hi+1n || last.tapped!==r.tapped || last.fresh!==r.fresh);}
    last=r;
  }
  referenceChecks++;
}
for(const s of ["CAT_YOU","CAT_BAYLEN","CLUE"]){
  for(let k=0;k<120;k++){
    command(s,BigInt(1+pick(24)));
    for(let j=0;j<40;j++){
      let id=BigInt(1+pick(ref.items.length));
      if(s==="CLUE"){
        command("choose",id,true,ref.items[Number(id)-1].dead);
      }else switch(pick(6)){
        case 0: command("enter",BigInt(1+pick(5)));break;
        case 1: command("resolve",BigInt(1+pick(Math.max(1,ref.due))),true,!ref.due);break;
        case 2: if(ref.due)command("resolve",BigInt(ref.due));command("turn");break;
        default: command("choose",id);
      }
    }
  }
}
command("CAT_YOU",1n);
for(const [op,n] of [["turn"],["resolve",0n],["resolve",2n],["choose",0n],["choose",2n],["enter",-1n],["enter",0n]])command(op,n,true,true);
command("CLUE",3n);command("choose",2n);command("choose",2n,true,true);
command("choose",1n);command("choose",3n);
assert.equal(lab.live+999n,999n);assert.equal(lab.resolved,3n);
for(const n of [6734898n,9007199254740993n,10n**60n+1234567n]){
  const mid=(n+1n)/2n;
  command("CAT_YOU",n,false);command("choose",mid,false);
  assert.deepEqual([...lab.piles().values()],[n-1n,1n]);assert.equal(lab.ranges.length,3);
  command("choose",mid,false);assert.equal(lab.ranges.length,1);
  command("resolve",1n,false);assert.equal(lab.pending,n-1n);
  command("resolve",n-1n,false);assert.equal(lab.resolved,n);
  command("CAT_BAYLEN",n,false);command("enter",n,false);assert.equal(lab.pending,1n);
  command("resolve",1n,false);command("enter",n,false);assert.equal(lab.pending,0n);
  command("turn",undefined,false);command("enter",1n,false);assert.equal(lab.pending,1n);
  command("CLUE",n,false);command("choose",mid,false);command("choose",mid,false,true);
  assert.equal(lab.live,n-1n);assert.equal(lab.find(mid),undefined);
  assert.equal(lab.piles().size,1);assert.equal(lab.ranges.length,2);
}
// Synthetic trigger sequence, first as individual resolutions and then as batches.
const batches=[2,5,7], life=20n;
const count=batches.reduce((a,b)=>a+b,0);
command("CAT_YOU",BigInt(count));
for(let i=1;i<=count;i++){
  command("resolve",1n);
  assert.equal(life+lab.resolved,life+BigInt(i));
}
command("CAT_YOU",BigInt(count));
let total=life;
for (const n of batches) {
  command("resolve",BigInt(n));
  total+=BigInt(n);
  assert.equal(life+lab.resolved,total);
}
assert.equal(lab.pending,0n);
const j=spawnSync('java',['-Xmx32m','-cp',process.argv[2]||'out','Trace'],
  {input:ops.join('\n')+'\n',encoding:'utf8',maxBuffer:16000000});
assert.equal(j.status,0,j.stderr);
const lines=j.stdout.trim().split(/\r?\n/);assert.equal(lines.length,outputs.length);
for(let i=0;i<outputs.length;i++)assert.equal(lines[i],outputs[i],"Mismatch "+i+" "+ops[i]);
console.log("PASS | 14 synthetic life gains resolved individually and in three batches");
console.log("PASS | 360 seeded small boards | "+referenceChecks+" states vs individual objects");
console.log("PASS | "+outputs.length+" Java/JS snapshots agree, including "+invalid+" rejected operations");
console.log("PASS | 6,734,898, 2^53+1 and 10^60+1,234,567 | split, join, triggers, sacrifice");
console.log("PASS | compression matches a small model. These checks do not run Forge or Android.");
