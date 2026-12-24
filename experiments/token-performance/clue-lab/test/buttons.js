"use strict";
const assert=require("node:assert/strict"),vm=require("node:vm"),fs=require("node:fs");
const html=fs.readFileSync(__dirname+"/../Arcana-Clue-Lab.html","utf8");
class E{
  constructor(){this.children=[];this.attrs={};this.events={};this.style={};this.value="";}
  set textContent(s){this.children=[];this.t=String(s);}
  get textContent(){return (this.t||"")+this.children.map(c=>c.textContent).join("");}
  replaceChildren(){this.textContent="";}
  append(c){this.children.push(c);}
  setAttribute(k,v){this.attrs[k]=v;}
  addEventListener(k,f){this.events[k]=f;}
  click(){if(!this.disabled)this.onclick();}
}
const elements=new Map();
for(const a of html.matchAll(/ id="(\w+)"/g)){
  assert(!elements.has(a[1]));elements.set(a[1],new E());
}
const el=id=>{assert(elements.has(id),id);return elements.get(id);};
const document={getElementById:el,createElement:()=>new E()};
vm.runInNewContext(html.split("<script>")[1].split("</script>")[0],{document});
const tap=id=>el(id).click(),read=id=>el(id).textContent;
const input=s=>{el("target").value=s;el("target").events.input();};
const expect=(id,v)=>assert.equal(read(id),v,id);
expect("big","500");expect("before","501");expect("after","2");expect("take","Sacrifice #250");
assert.equal(el("examples").children.length,3);
tap("take");expect("big","499");expect("take","Sacrifice #251");tap("prev");expect("take","Sacrifice #249");
tap("retry");assert.match(read("note"),/Blocked/);expect("big","499");
input("250");assert(el("take").disabled);input("250.1");assert(el("take").disabled);
input("500");tap("next");expect("take","Sacrifice #1");tap("prev");expect("take","Sacrifice #500");
tap("reset");expect("big","500");assert(el("retry").hidden);
tap("mixed");expect("big","8");expect("after","4");
tap("next");expect("take","Sacrifice #10");assert.match(read("pair"),/sa73/);
el("groups").children[2].click();expect("take","Sacrifice #12");
tap("take");expect("big","7");expect("take","Sacrifice #13");
for(let i=0;i<7;i++)tap("take");
expect("big","0");assert(el("next").disabled && el("take").disabled);
tap("locked");expect("take","Need two mana");assert(el("take").disabled);
tap("take");expect("big","500");
tap("huge");expect("big","6,734,898");expect("take","Sacrifice #3,367,449");
tap("take");tap("retry");expect("big","6,734,897");assert.match(read("note"),/Blocked/);
input("6,734,898");tap("take");expect("take","Sacrifice #1");
tap("plain");expect("totals","1 Clue action · 0 draws");
console.log("PASS | generated HTML in Node with a minimal DOM, four boards, all buttons and input paths");
