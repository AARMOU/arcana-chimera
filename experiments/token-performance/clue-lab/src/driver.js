const $=id=>document.getElementById(id);
const text=(id,v)=>{$(id).textContent=v;};
const fmt=n=>n.toLocaleString("en-US");
const number=(n,str)=>fmt(n)+" "+str+(n===1?"":"s");
const modes=["plain","mixed","locked","huge"];
let game,mode,last,serial=0;
function note(s,kind=""){text("note",s);$("note").className=kind;}
function ranges(row){
  return row.runs.slice(0,8).map(([,s,,n])=>n===1?fmt(s):fmt(s)+"–"+fmt(s+n-1)).join(", ")+(row.runs.length>8?" …":"");
}
function target(){
  const raw=$("target").value.trim();
  if(!/^(?:\d+|\d{1,3}(?:,\d{3})+)$/.test(raw))return null;
  return game.pick(Number(raw.replaceAll(",","")));
}
function choose(id){
  $("target").value=id?fmt(id):"";
  show();
}
function show(){
  const p=target(), ok=p&&p.row.pay;
  $("take").disabled=!ok;
  text("take",!game.size?"No Clues left":!p?"Choose a live Clue":ok?"Sacrifice #"+fmt(p.id):"Need two mana");
  text("flag",!game.size?"Empty":!p?"Check ID":ok?"Ready":"No mana");
  text("pair",p?"Source "+p.action.sourceId+"   ·   Ability "+p.action.abilityId:game.size?"That ID isn’t in play. Use the arrows to find a live Clue.":"All Clues have left play.");
  $("pair").className=p?"":"warn";
  text("detail",p?[p.row.name+" Clues",number(p.row.count,"source")+" in "+number(p.row.runs.length,"range"),
    "IDs  "+ranges(p.row),"",p.row.pay?"Command preview":"Disabled choice · no command",JSON.stringify(p.action,null,2)].join("\n"):"Choose a live ID first.");
  for(let i=0;i<game.rows.length;i++)$("groups").children[i].setAttribute("aria-pressed",String(!!p && p.row===game.rows[i]));
}
function update(id){
  text("big",fmt(game.size));
  text("totals",number(game.rows.length,"Clue action")+" · "+number(game.draws,"draw"));
  const box=$("groups");box.replaceChildren();
  for(const row of game.rows){
    const b=document.createElement("button"), s=document.createElement("span");
    b.textContent=row.name+" ×"+fmt(row.count);
    s.textContent=mode==="mixed"?ranges(row):"Pick middle";
    b.append(s);b.onclick=()=>choose(Clues.at(row,Math.floor((row.count-1)/2)));
    box.append(b);
  }
  $("prev").disabled=$("next").disabled=game.size<2;
  $("target").disabled=!game.size;
  $("retry").hidden=!last;
  if(last)text("retry","Try #"+fmt(last.id)+" again");
  choose(id);
}
function closest(v,d){
  let best=null,wrap=null;
  for(const row of game.rows)for(const [,s,,n] of row.runs){
    const e=s+n-1;
    if(d===1){
      if(wrap===null || s<wrap)wrap=s;
      if(e>v){const x=Math.max(v+1,s);if(best===null || x<best)best=x;}
    }else{
      if(wrap===null || e>wrap)wrap=e;
      if(s<v){const x=Math.min(e,v-1);if(best===null || x>best)best=x;}
    }
  }
  return best??wrap;
}
function start(m){
  mode=m;last=null;
  const large=m==="huge";
  let example=fixtures[m];
  if(large){
    example=JSON.parse(JSON.stringify(fixtures.plain));
    example.clueGroups[0].count=example.clueGroups[0].runs[0][3]=6734898;
  }
  game=new Clues(example,++serial*10000000);
  for(const el of modes)$(el).setAttribute("aria-pressed",String(el===m));
  const data=stats[m==="mixed"?3:m==="locked"?2:0];
  text("before",fmt(game.size+1));
  text("after",fmt(game.rows.length+1));
  $("sizes").hidden=large;$("stress").hidden=!large;
  if(!large){
    text("beforeBytes",fmt(data.beforeBytes)+" B");text("afterBytes",fmt(data.afterBytes)+" B");
    const ratio=data.afterBytes/data.beforeBytes;
    $("newBar").style.width=(100*ratio)+"%";
    text("saving",(100*(1-ratio)).toFixed(1)+"% fewer bytes for these choices, measured before transport compression.");
  }
  text("intro",m==="locked"?"Your Clues are visible. The cost check disables every activation.":m==="mixed"?"Pick a row or an ID. The marked Clue keeps its own action.":"Draw one card. Pick any live ID or use the suggested Clue.");
  note(m==="locked"?"Choose another board to test a paid activation.":m==="mixed"?"Some IDs are missing. Use the arrows to skip the gaps.":large?"Only the menu is simulated. No need to make millions of cards.":"Sacrifice one, then try that same ID again.");
  update(m==="mixed"?6:Math.ceil(game.size/2));
}
for(const id of modes)$(id).onclick=()=>start(id);
$("reset").onclick=()=>start(mode);
$("target").addEventListener("input",show);
$("target").addEventListener("keydown",e=>{if(e.key==="Enter")$("take").click();});
for(const [id,d] of [["prev",-1],["next",1]])$(id).onclick=()=>choose(closest(target()?.id||0,d));
$("take").onclick=()=>{
  const p=target();
  try{
    const done=game.take(p);last=p;
    update(closest(p.id,1));
    note("Sacrificed #"+fmt(p.id)+" using "+done.abilityId+". Drew one card. "+fmt(game.size)+" Clues remain.","good");
  }catch(e){note(e.message,"warn");}
};
$("retry").onclick=()=>{
  if(!last)return;
  try{game.take(last);note("Unexpected replay. Reset the board.","warn");}
  catch(e){note(game.pick(last.id)?"Old menu refused.":"Blocked. #"+fmt(last.id)+" is gone. No extra card drawn.","good");}
};
for(const d of stats.filter(x=>x.before===1181)){
  const tr=document.createElement("tr");
  for(const v of [d.eligible,d.before,d.after,d.before-d.after]){
    const td=document.createElement("td");td.textContent=fmt(v);tr.append(td);
  }
  $("examples").append(tr);
}
start("plain");
