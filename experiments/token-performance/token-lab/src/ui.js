"use strict";
const $=id=>document.getElementById(id);
const txt=(id,s)=>{$(id).textContent=s;};
const fmt=n=>n.toLocaleString("en-US");
const plural=(n,name)=>fmt(n)+" "+name+(n===1||n===1n?"":"s");
const big=id=>{
  const v=$(id).value.trim();
  if(!/^(?:\d+|\d{1,3}(?:,\d{3})+)$/.test(v))throw Error("Use whole numbers, like 1,000.");
  const n=BigInt(v.replaceAll(",",""));
  if(n<1n) throw Error("Use a number greater than zero.");
  return n;
};
let game;
const clue=()=>game.scene==="CLUE", mine=()=>game.scene==="CAT_YOU";
const clueCount=3n, base=999n;
function status(s,bad=false){
  txt("message",s);$("message").classList.toggle("bad",bad);
}
function select(){
  const id=big("id");
  const r=game.find(id);
  if(!r) throw Error("That ID isn’t in play. Inspect token IDs to see what’s left.");
  return [id,r];
}
function pickName(){
  let name=clue()?"Sacrifice one":"Tap one";
  if(!clue()){
    try{if(select()[1].tapped) name="Untap one";}catch{}
  }
  txt("pick",game.live?name:"All gone");
}
function draw(){
  $("catIcon").toggleAttribute("hidden",clue());$("glassIcon").toggleAttribute("hidden",!clue());
  txt("kind",clue()?"Your remaining Clues":mine()?"Your Cat tokens":"Baylen’s Cat tokens");
  const v=fmt(game.live);
  $("count").className=v.length>14?"long":v.length>9?"medium":"";
  txt("count",v);
  const groups=game.piles();
  txt("memory",plural(groups.size,"pile")+" · "+plural(game.ranges.length,"ID range"));
  $("groups").replaceChildren();
  for(const [key,size] of [...groups.entries()].sort((a,b)=>a[0]===b[0]?0:a[0]>b[0]?-1:1)){
    const row=document.createElement("div"),icon=document.createElement("i"),name=document.createElement("span"),num=document.createElement("b");
    const tapped=key[0]==="T", fresh=key[1]==="F";
    icon.className=tapped?"tick tilt":"tick";
    icon.setAttribute("aria-hidden","true");
    name.textContent=clue()?"Available":(tapped?"Tapped":"Untapped")+(game.turn>1?(fresh?" · new":" · older"):"");
    num.textContent=fmt(size);
    row.className="group";row.append(icon,name,num);$("groups").append(row);
  }
  if(!game.live) txt("groups","All three Clues have left play.");
  txt("spans",game.ranges.slice(0,80).map(r=>"#"+fmt(r.lo)+(r.hi>r.lo?" – #"+fmt(r.hi):"")+
     "   "+(r.tapped?"Tapped":"Untapped")+(clue()?"":r.fresh?" · this turn":" · older")).join("\n")+
     (game.ranges.length>80?"\nShowing the first 80 ranges.":"")||"No live IDs");
  $("id").disabled=$("pick").disabled=!game.live;
  pickName();
  $("clueInfo").hidden=!clue();$("resolver").hidden=$("more").hidden=clue();
  txt("watcher",clue()?"Clue sacrifices":mine()?"Haliya":"Caretaker’s Talent");
  txt("badge",clue()?"Model":"Turn "+game.turn);
  txt("rule",clue()?"Start with three existing Clues and 999 other permanents. Each sacrifice assumes you paid {2} and the draw resolved.":
    mine()?"Your Haliya triggers once per Cat. Baylen’s Talent sees none of your Cats.":
    "Baylen’s Talent triggers on the first qualifying batch each turn. Your Haliya sees none of Baylen’s Cats.");
  txt("pendingLabel",clue()?"Total permanents":"Triggers waiting");
  txt("pending",fmt(clue()?base+game.live:game.pending));
  txt("resolvedLabel",mine()?"Life gained":clue()?"Cards drawn":"Baylen’s draws");
  txt("resolved",fmt(game.resolved));
  $("one").disabled=!game.pending;
  $("rest").disabled=game.pending<2n;
  $("turn").disabled=!!game.pending;
  $("rest").hidden=$("assume").hidden=!mine();
  txt("one",mine()?"Resolve one":"Resolve draw");
  txt("batchText",mine()?"More Cats add more +1 life triggers. You can pause after any one of them.":
    game.talentUsed?"Talent has triggered this turn. Add another batch to test its limit.":"Talent is ready. Add a batch to trigger it again.");
  txt("turnHint",game.pending?"Resolve the pending triggers before moving to the next turn.":"Next turn resets trigger limits and marks existing tokens as older. Other turn steps are outside this model.");
  txt("clueNote","The remaining Clues keep their original IDs. Try choosing the same ID twice.");
}
function start(scene){
  game=new TokenLab(scene,scene==="CLUE"?clueCount:6734898n);
  for(const [id,k] of [["you","CAT_YOU"],["baylen","CAT_BAYLEN"],["clue","CLUE"]])$(id).setAttribute("aria-pressed",String(scene===k));
  $("id").value=clue()?"1":fmt((game.live+1n)/2n);
  $("amount").value="6,734,898";
  draw();
  status(clue()?"Try sacrificing the three Clues one at a time.":"Tap the middle Cat. The rest stay together in one pile.");
}
function action(id,run){
  $(id).addEventListener("click",()=>{
    try{
      const info=run();draw();status(info);
      if(id==="add" || id==="turn") txt("turnHint",info+" "+$("turnHint").textContent);
    }
    catch(e){status(e.message,true);if(id==="add")txt("turnHint",e.message);}
  });
}
$("you").onclick=()=>start("CAT_YOU");
$("baylen").onclick=()=>start("CAT_BAYLEN");
$("clue").onclick=()=>start("CLUE");
$("reset").onclick=()=>start(game.scene);
$("id").addEventListener("input",pickName);
action("pick",()=>{
  const [id,r]=select(),a=r.tapped;
  game.choose(id);
  if(clue()){
    $("id").value=game.live?fmt(game.ranges[0].lo):"";
    return "Clue #"+fmt(id)+" left play. "+fmt(base+game.live)+" permanents remain.";
  }
  $("id").value=fmt(id);
  return (a?"Untapped":"Tapped")+" #"+fmt(id)+". "+
    (game.ranges.length===1?"All IDs fit in one range again.":"Only this Cat changed. Its ID stayed the same.");
});
action("one",()=>{game.resolve(1n);return mine()?"Gained 1 life. "+plural(game.pending,"trigger")+" left.":"Baylen drew one card. Talent is spent this turn.";});
action("rest",()=>{
  const n=game.pending;game.resolve(n);return "Gained "+fmt(n)+" life with no responses.";
});
action("add",()=>{
  const n=big("amount"),old=game.pending;
  if((game.issued+n).toString().length>90)throw Error("Use a total of up to 90 digits in this demo.");
  game.enter(n);$("amount").value=fmt(n);
  return "Added "+plural(n,"Cat")+". "+plural(game.pending-old,"new trigger")+".";
});
action("turn",()=>{game.newTurn();return "Turn "+game.turn+". Older Cats keep their IDs.";});
for(const [id,key] of [["id","pick"],["amount","add"]]){
  $(id).addEventListener("keydown",e=>{if(e.key==="Enter")$(key).click();});
}
start("CAT_YOU");
