import file from '@system.file';

const PATH = 'internal://app/notels-lite-';
const MAX = 8;
const LIMIT = 160;
const ALPHABETS = [
 ['абвгде','ёжзийк','лмнопр','стуфхц','чшщъыь','эюя.,!'],
 ['abcdef','ghijkl','mnopqr','stuvwx','yz.,!?','012345'],
 ['012345','6789+-','!?.,:;','()[]/=', '@#%&_*','\"\'<>$~']
];
let snapshot = {rev:0, items:[]};
let slot = 1;
let editing = -1;
let position = 0;
let language = 0;
let group = -1;
let upper = false;

function readSlot(n, done) {
 file.readText({uri:PATH+n+'.json', success:function(data) {
   try {
     const x=JSON.parse(data.text);
     if (!x || typeof x.rev!=='number' || x.rev<1 || x.rev%1!==0 || !Array.isArray(x.items) || x.items.length>MAX) throw Error('format');
     for(let i=0;i<x.items.length;i++){
       const v=x.items[i];
       if(!v || typeof v.text!=='string' || v.text.length>LIMIT || (v.kind!=='note' && v.kind!=='task') || typeof v.done!=='boolean') throw Error('item');
     }
     done(x,'ok');
   } catch(e){done(null,'bad');}
 },fail:function(data,code){done(null,code===301?'missing':'io');}});
}

export default {
 data:{
  home:true, listing:false, editor:false, confirm:false, ready:false, busy:false,
  status:'Загрузка…', heading:'', kind:'note', draft:'', preview:'', count:'0/160',
  itemText:'Нет записей', itemCount:'0/0', toggleLabel:'Готово', hasItem:false, isTask:false,
  keys:['абвгде','ёжзийк','лмнопр','стуфхц','чшщъыь','эюя.,!'], langLabel:'RU', caseLabel:'а'
 },
 onInit(){
  const self=this;
  readSlot(0,function(a,sa){readSlot(1,function(b,sb){
   if(sa==='io'||sb==='io'||(!a&&!b&&(sa!=='missing'||sb!=='missing'))){
     self.status='Ошибка чтения. Запись отключена';return;
   }
   if(a && (!b||a.rev>=b.rev)){snapshot=a;slot=0;}
   else if(b){snapshot=b;slot=1;}
   else {snapshot={rev:0,items:[]};slot=1;}
   self.ready=true;self.status=(sa==='bad'||sb==='bad')?'Восстановлена копия':'Локально • офлайн';
  });});
 },
 show(screen){this.home=screen==='home';this.listing=screen==='list';this.editor=screen==='edit';this.confirm=screen==='confirm';},
 notes(){if(!this.ready||this.busy)return;this.kind='note';position=0;this.refresh();this.show('list');},
 tasks(){if(!this.ready||this.busy)return;this.kind='task';position=0;this.refresh();this.show('list');},
 indices(){let result=[];for(let i=0;i<snapshot.items.length;i++){if(snapshot.items[i].kind===this.kind)result.push(i);}return result;},
 refresh(){
  const ids=this.indices();
  position=Math.max(0,Math.min(position,ids.length-1));
  this.hasItem=ids.length>0;this.isTask=this.kind==='task';
  this.heading=this.isTask?'Задачи':'Заметки';
  this.itemCount=ids.length?(position+1)+'/'+ids.length:'0/0';
  const item=this.hasItem?snapshot.items[ids[position]]:null;
  this.itemText=item?item.text:'Нет записей';
  this.toggleLabel=item&&item.done?'Вернуть':'Выполнено';
 },
 prev(){if(this.busy)return;position--;this.refresh();},
 next(){if(this.busy)return;position++;this.refresh();},
 backHome(){if(this.busy)return;this.show('home');},
 newItem(){if(this.busy||!this.ready)return;if(snapshot.items.length>=MAX){this.status='Лимит: 8 записей';return;}editing=-1;this.openEditor('');},
 editItem(){if(this.busy||!this.hasItem)return;editing=this.indices()[position];this.openEditor(snapshot.items[editing].text);},
 openEditor(text){this.draft=text;group=-1;this.refreshKeys();this.refreshDraft();this.status='';this.show('edit');},
 refreshDraft(){this.preview=this.draft.slice(-32)||'Введите текст';this.count=this.draft.length+'/'+LIMIT;},
 refreshKeys(){
  let values=group<0?ALPHABETS[language].slice():ALPHABETS[language][group].split('');
  if(upper)values=values.map(function(v){return v.toUpperCase();});
  this.keys=values;this.langLabel=['RU','EN','123'][language];this.caseLabel=upper?'А':'а';
 },
 key(n){
  if(this.busy)return;
  if(group<0){group=n;this.refreshKeys();return;}
  this.append(this.keys[n]);group=-1;this.refreshKeys();
 },
 k0(){this.key(0);},k1(){this.key(1);},k2(){this.key(2);},k3(){this.key(3);},k4(){this.key(4);},k5(){this.key(5);},
 append(ch){if(this.busy)return;if(this.draft.length+ch.length<=LIMIT)this.draft+=ch;else this.status='Лимит текста';this.refreshDraft();},
 space(){this.append(' ');}, erase(){if(this.busy)return;if(group>=0){group=-1;this.refreshKeys();return;}this.draft=this.draft.slice(0,-1);this.refreshDraft();},
 changeLanguage(){if(this.busy)return;language=(language+1)%3;group=-1;this.refreshKeys();},
 changeCase(){if(this.busy)return;upper=!upper;this.refreshKeys();},
 cancel(){if(this.busy)return;this.status='Черновик отменён';this.refresh();this.show('list');},
 save(){
  if(this.busy||!this.ready)return;
  const text=this.draft.trim();
  if(!text){this.status='Введите текст';return;}
  const items=snapshot.items.slice();
  if(editing<0){if(items.length>=MAX){this.status='Лимит: 8 записей';return;}items.unshift({kind:this.kind,text:text,done:false});}
  else {items[editing]={kind:this.kind,text:text,done:items[editing].done};}
  this.persist(items,true);
 },
 toggle(){if(this.busy||!this.hasItem||!this.isTask)return;const i=this.indices()[position], items=snapshot.items.slice(), v=items[i];items[i]={kind:v.kind,text:v.text,done:!v.done};this.persist(items,false);},
 askDelete(){if(this.busy||!this.hasItem)return;this.show('confirm');},
 noDelete(){if(this.busy)return;this.show('list');},
 deleteItem(){if(this.busy||!this.hasItem)return;const items=snapshot.items.slice();items.splice(this.indices()[position],1);this.persist(items,true);},
 persist(items,returnToList){
  if(this.busy||!this.ready)return;
  const self=this, target=1-slot, next={rev:snapshot.rev+1,items:items}, payload=JSON.stringify(next);
  // All supported characters are BMP; 3 bytes per code unit is a safe upper bound.
  // JSON punctuation is ASCII, so use exact UTF-8 count to keep each snapshot under 4KB.
  let bytes=0;for(let i=0;i<payload.length;i++){const c=payload.charCodeAt(i);bytes+=c<128?1:(c<2048?2:3);}
  if(bytes>4096){this.status='Недостаточно места';return;}
  this.busy=true;this.status='Сохранение…';
  file.writeText({uri:PATH+target+'.json',text:payload,append:false,success:function(){
    readSlot(target,function(check,state){
      self.busy=false;
      if(state!=='ok'||JSON.stringify(check)!==payload){self.status='Запись не подтверждена';return;}
      snapshot=next;slot=target;self.status='Сохранено локально';
      if(returnToList){position=0;self.show('list');}
      self.refresh();
    });
  },fail:function(){self.busy=false;self.status='Ошибка записи. Повторите';}});
 }
};
