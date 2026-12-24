"use strict";
const assert=require("node:assert/strict"),fs=require("node:fs"),vm=require("node:vm");
const html=fs.readFileSync(__dirname+"/../Arcana-Token-Lab.html","utf8");
class Element{
  constructor(){this.children=[];this.events={};this.value="";this.hidden=false;this.attrs={};this.classList={toggle:(key,v)=>{this.attrs[key]=v;}};}
  set textContent(v){this.children=[];this.text=String(v);}
  get textContent(){return (this.text||"")+this.children.map(c=>c.textContent).join("");}
  append(...args){this.children.push(...args);}
  replaceChildren(){this.textContent="";}
  setAttribute(key,val){this.attrs[key]=val;}
  toggleAttribute(key,val){this.attrs[key]=val;}
  addEventListener(name,f){this.events[name]=f;}
  click(){if(!this.disabled)(this.onclick||this.events.click)();}
}
const elements=new Map();
for(const match of html.matchAll(/ id="([\w-]+)"/g)){
  assert(!elements.has(match[1]));elements.set(match[1],new Element());
}
function get(k){assert(elements.has(k),k);return elements.get(k);}
const document={getElementById:get,createElement:()=>new Element()};
vm.runInNewContext(html.split('<script>')[1].split('</script>')[0],{document});
const tap=id=>get(id).click(), read=id=>get(id).textContent,check=(id,v)=>assert.equal(read(id),v,id);
check("count","6,734,898");check("memory","1 pile · 1 ID range");
assert.equal(get("id").value,"3,367,449");tap("pick");check("pick","Untap one");
check("memory","2 piles · 3 ID ranges");check("groups","Untapped6,734,897Tapped1");
check("pending","6,734,898");tap("one");check("pending","6,734,897");check("resolved","1");
tap("pick");check("memory","1 pile · 1 ID range");
tap("turn");check("badge","Turn 1");tap("rest");check("resolved","6,734,898");
tap("turn");check("badge","Turn 2");get("amount").value="3";tap("add");
check("pending","3");check("count","6,734,901");check("memory","2 piles · 2 ID ranges");
get("amount").value="0.5";tap("add");check("count","6,734,901");assert(get("message").attrs.bad);
tap("baylen");check("pending","1");tap("add");check("pending","1");check("count","13,469,796");
tap("one");check("resolved","1");tap("add");check("pending","0");
tap("turn");tap("add");check("pending","1");check("badge","Turn 2");
tap("clue");check("pending","1,002");assert(get("resolver").hidden);assert(get("more").hidden);
get("id").value="2";tap("pick");check("memory","1 pile · 2 ID ranges");check("pending","1,001");
get("id").value="2";tap("pick");check("pending","1,001");assert(get("message").attrs.bad);
get("id").value="1";tap("pick");tap("pick");check("pending","999");check("resolved","3");
assert(get("pick").disabled);
tap("reset");check("pending","1,002");tap("you");check("memory","1 pile · 1 ID range");
get("amount").value="9007199254740993";tap("add");check("count","9,007,199,261,475,891");
get("id").value="9007199254740993";get("id").events.input();tap("pick");check("pick","Untap one");
assert.match(read("spans"),/9,007,199,254,740,993/);
console.log("PASS | HTML event handlers, 3 scenarios, large IDs, reset and error paths in Node with a minimal DOM.");
