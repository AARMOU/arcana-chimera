"use strict";
// A small offline consumer. Slot means position in the original, ungrouped legalActions.
// The isolated activation example assumes an available {2} for each payable activation.
class Clues {
  constructor(envelope,windowId){
    this.data=JSON.parse(JSON.stringify(envelope));
    this.epoch=windowId;
    this.draws=0;
    this.rows=this.read();
  }
  read(){
    const groups=this.data.clueGroups||[], plain=this.data.legalActions;
    const frozen=[], used=[];
    for(const g of groups){
      let count=0;
      for(const span of g.runs){
        if(span.length!==4 || !span.every(Number.isSafeInteger) || span.some(v=>v<0) || !span[3])throw Error("Invalid run");
        count+=span[3];used.push(span);
      }
      if(!count || count!==g.count)throw Error("Wrong group count");
      frozen.push({name:g.tapped?"Tapped":"Untapped",pay:g.isAffordable,runs:g.runs,count:g.count,group:g});
    }
    // Ordinary actions occupy the original slots omitted by all compressed spans.
    used.sort((a,b)=>a[0]-b[0]);
    let k=0,slot=0;
    const ordinary=(o,index)=>{
      if(o.actionType==="PassPriority")return;
      if(o.actionType!=="ActivateAbility")throw Error("Unexpected demo action");
      const source=Number(o.action.sourceId.slice(1)),ability=Number(o.action.abilityId.slice(2));
      frozen.push({name:"Marked",pay:o.isAffordable,runs:[[index,source,ability,1]],count:1,ordinary:o});
    };
    for(const r of used){
      if(r[0]<slot || r[0]-slot>plain.length-k)throw Error("Non-invertible action slots");
      while(slot<r[0])ordinary(plain[k++],slot++);
      slot+=r[3];
    }
    while(k<plain.length)ordinary(plain[k++],slot++);
    return frozen;
  }
  get size(){return this.rows.reduce((a,r)=>a+r.count,0);}
  pick(id){
    if(!Number.isSafeInteger(id)||id<=0)return null;
    for(const row of this.rows)for(const [slot,source,ability,n] of row.runs){
      const i=id-source;
      if(i>=0&&i<n){
        const action=row.ordinary?{...row.ordinary.action}:
          {type:"ActivateAbility",playerId:row.group.playerId,abilityId:"sa"+(ability+i),sourceId:"f"+id};
        return {row,slot:slot+i,id,action,epoch:this.epoch};
      }
    }
    return null;
  }
  static at(row,index){
    for(const [,s,,n] of row.runs){
      if(index<n && index>=0)return s+index;
      index-=n;
    }
    throw Error("No such member");
  }
  take(request){
    if(!request || request.epoch!==this.epoch)throw Error("That choice came from an earlier menu.");
    const p=this.pick(request.id);
    if(!p)throw Error("That Clue is no longer available.");
    if(!p.row.pay)throw Error("You need two mana to use this Clue.");
    if(p.action.playerId!=="offline-you" || p.slot!==request.slot ||
       !["type","playerId","abilityId","sourceId"].every(k=>p.action[k]===request.action[k]))
      throw Error("Wrong source, ability or player.");
    // Simulate the next menu after just this one object leaves. No list of all IDs.
    if(p.row.ordinary)this.data.legalActions.splice(this.data.legalActions.indexOf(p.row.ordinary),1);
    for(const g of (this.data.clueGroups||[])){
      const next=[];
      for(const [slot,source,ability,n] of g.runs){
        const i=p.slot-slot;
        if(i<0)next.push([slot-1,source,ability,n]);
        else if(i>=n)next.push([slot,source,ability,n]);
        else{
          if(i>0)next.push([slot,source,ability,i]);
          if(i<n-1)next.push([slot+i,source+i+1,ability+i+1,n-i-1]);
          g.count--;
        }
      }
      g.runs=next;
    }
    this.data.clueGroups=(this.data.clueGroups||[]).filter(g=>g.count);
    if(!this.data.clueGroups.length)delete this.data.clueGroups;
    this.epoch++;this.draws++;this.rows=this.read();
    return p.action;
  }
}
if(typeof module!=="undefined" && module.exports)module.exports=Clues;
