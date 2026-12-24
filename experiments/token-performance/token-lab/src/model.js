"use strict";
// The browser uses BigInt end points throughout. An ID is stable even after its neighbors leave.
class TokenLab {
  constructor(scene,n) {
    if (!["CAT_YOU","CAT_BAYLEN","CLUE"].includes(scene)) throw Error("Unknown scenario");
    this.scene=scene; this.turn=1; this.talentUsed=false;
    this.issued=0n; this.live=0n; this.pending=0n; this.resolved=0n; this.ranges=[];
    if(scene==="CLUE") this._allocate(n,false);
    else this.enter(n);
  }
  static _put(a,lo,hi,tapped,fresh) {
    if(lo>hi) return;
    const tail=a[a.length-1];
    if(tail && tail.tapped===tapped && tail.fresh===fresh && tail.hi+1n===lo) tail.hi=hi;
    else a.push({lo,hi,tapped,fresh});
  }
  _allocate(n,fresh) {
    if(typeof n!=="bigint" || n<=0n) throw Error("Use a positive whole number.");
    TokenLab._put(this.ranges,this.issued+1n,this.issued+n,false,fresh);
    this.issued+=n; this.live+=n;
  }
  enter(n) {
    if(this.scene==="CLUE") throw Error("This example uses existing Clues.");
    this._allocate(n,true);
    if(this.scene==="CAT_YOU") this.pending+=n;
    else if(!this.talentUsed) {this.pending++; this.talentUsed=true;}
  }
  resolve(n) {
    if(typeof n!=="bigint" || n<=0n || n>this.pending) throw Error("Too few pending triggers.");
    this.pending-=n; this.resolved+=n;
  }
  newTurn() {
    if(this.scene==="CLUE" || this.pending) throw Error("Resolve pending triggers first.");
    const a=[];
    for(const r of this.ranges) TokenLab._put(a,r.lo,r.hi,r.tapped,false);
    this.ranges=a; this.turn++; this.talentUsed=false;
  }
  find(id) {return this.ranges.find(r=>r.lo<=id && id<=r.hi);}
  choose(id) {
    const t=typeof id==="bigint" && this.find(id);
    if(!t) throw Error("Choose an ID that is still in play.");
    const a=[];
    for(const r of this.ranges) {
      if(r!==t) {TokenLab._put(a,r.lo,r.hi,r.tapped,r.fresh); continue;}
      TokenLab._put(a,t.lo,id-1n,t.tapped,t.fresh);
      if(this.scene==="CLUE") {this.live--;this.resolved++;}
      else TokenLab._put(a,id,id,!t.tapped,t.fresh);
      TokenLab._put(a,id+1n,t.hi,t.tapped,t.fresh);
    }
    this.ranges=a;
  }
  piles() {
    const groups=new Map();
    for(const r of this.ranges) {
      const k=(r.tapped?"T":"U")+(r.fresh?"F":"O");
      groups.set(k,(groups.get(k)||0n)+r.hi-r.lo+1n);
    }
    return groups;
  }
  snapshot() {
    const head=[this.live,this.issued,this.pending,this.resolved,this.turn,Number(this.talentUsed),this.piles().size];
    return head.join("/")+this.ranges.map(r=>"|"+r.lo+"-"+r.hi+(r.tapped?"T":"U")+(r.fresh?"F":"O")).join("");
  }
}
if(typeof module!=="undefined" && module.exports) module.exports=TokenLab;
