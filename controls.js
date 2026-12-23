// 保留原表单字段，复用已有校验、联动和存储逻辑。
let picker=null;
function closePicker(focus=true){
  if(!picker)return false;
  const {panel,trigger}=picker;
  picker=null;
  panel.remove();
  trigger.setAttribute('aria-expanded','false');
  if(focus)trigger.focus({preventScroll:true});
  return true;
}

function optionIcon(field,value){
  if(field.name==='category')return db.categories.find(c=>c.id===Number(value))?.icon;
  if(field.name==='life')return value==='active'?'CircleCheck':'History';
  return 'Tag';
}

function setupPickers(form){
  for(const field of form.querySelectorAll('select,input[type=date]')){
    const date=field.type==='date',label=field.parentElement.firstChild.textContent;
    const trigger=document.createElement('button');
    trigger.type='button';
    trigger.className='field pick-trigger';
    trigger.setAttribute('aria-haspopup','dialog');
    trigger.setAttribute('aria-expanded','false');
    field.before(trigger);
    field.classList.add('pick-source');
    field.tabIndex=-1;
    field.setAttribute('aria-hidden','true');
    function render(){
      const value=date?field.value.replaceAll('-','/'):field.selectedOptions[0]?.textContent;
      const title=value||'选择日期';
      const symbol=date?'CalendarDays':optionIcon(field,field.value);
      trigger.setAttribute('aria-label',label+'，'+title);
      trigger.classList.toggle('blank',!field.value);
      trigger.classList.toggle('bad',!field.validity.valid);
      trigger.innerHTML=icon(symbol)+'<span class="truncate">'+esc(title)+'</span>'+icon('ChevronDown','arrow');
    }
    render();
    form.addEventListener('input',render);
    field.addEventListener('change',render);
    field.oninvalid=e=>{
      e.preventDefault();
      if(!picker){trigger.scrollIntoView({block:'center'});trigger.focus();open()}
    };
    function open(){
      if(picker?.field===field){closePicker();return}
      closePicker(false);
      const panel=document.createElement('div');
      panel.className='picker '+(date?'calendar':'choices');
      panel.setAttribute('role','dialog');
      panel.setAttribute('aria-label',label);
      panel.id='pick-panel';
      modal.append(panel);
      trigger.setAttribute('aria-expanded','true');
      picker={field,panel,trigger};
      if(date)calendar(field,panel);
      else{
        panel.style.width=Math.min(innerWidth-24,Math.max(190,trigger.offsetWidth))+'px';
        for(const opt of field.options){
          const btn=document.createElement('button');
          btn.type='button';
          btn.classList.toggle('chosen',opt.selected);
          btn.disabled=opt.disabled;
          btn.setAttribute('aria-pressed',String(opt.selected));
          btn.innerHTML=icon(optionIcon(field,opt.value))+'<span>'+esc(opt.textContent)+'</span>'+(opt.selected?icon('Check','tick'):'');
          btn.onclick=()=>commitChoice(opt.value);
          panel.append(btn);
        }
        placePicker();
        const selected=panel.querySelector('.chosen');
        if(selected){
          panel.scrollTop=selected.offsetTop-panel.clientHeight/2+selected.offsetHeight/2;
          selected.focus({preventScroll:true});
        }
      }
    }
    trigger.onclick=open;
    trigger.onkeydown=e=>{
      if(['ArrowDown','ArrowUp'].includes(e.key)){e.preventDefault();open()}
    };
  }
}
function commitChoice(value){
  const {field}=picker;
  field.value=value;
  closePicker();
  for(const type of ['input','change'])field.dispatchEvent(new Event(type,{bubbles:true}));
}
function placePicker(){
  if(!picker)return;
  const {trigger,panel}=picker,r=trigger.getBoundingClientRect();
  const gap=7,margin=10;
  const below=innerHeight-r.bottom-gap-margin,above=r.top-gap-margin;
  panel.style.maxHeight=Math.min(panel.matches('.choices')?288:420,innerHeight-2*margin)+'px';
  const h=panel.offsetHeight;
  const y=below>=h?r.bottom+gap:above>=h?r.top-gap-h:(innerHeight-h)/2;
  panel.style.top=Math.round(y)+'px';
  panel.style.left=Math.round(Math.max(margin,Math.min(r.left,innerWidth-panel.offsetWidth-margin)))+'px';
}

function calendar(field,panel){
  const now=today(),selected=field.value;
  const min=field.min||'0001-01-01',max=field.max||'9999-12-31';
  const clamp=v=>v<min?min:v>max?max:v;
  const pad=n=>String(n).padStart(2,'0');
  const monthKey=(year,month)=>String(year).padStart(4,'0')+'-'+pad(month+1);
  const inRange=key=>key>=min.slice(0,key.length)&&key<=max.slice(0,key.length);
  const cursor=clamp(selected||now);
  let mode='days';
  let year=Number(cursor.slice(0,4)),month=Number(cursor.slice(5,7))-1;
  function draw(){
    const first=monthKey(year,month);
    const start=Math.max(1,Math.min(9988,Math.floor(year/12)*12));
    const years=mode==='years',days=mode==='days';
    function canMove(n){
      if(years)return n<0?start>Number(min.slice(0,4)):start+11<Number(max.slice(0,4));
      if(!days)return year+n>=Number(min.slice(0,4))&&year+n<=Number(max.slice(0,4));
      const next=year*12+month+n;
      return next>=12&&next<120000&&inRange(monthKey(Math.floor(next/12),next%12));
    }
    panel.innerHTML=`<div class="cal-head">
      <button type="button" class="prev" aria-label="上一组" ${canMove(-1)?'':'disabled'}>${icon('ChevronLeft')}</button>
      <div><button type="button" class="year">${years?start+' – '+(start+11):year+'年'}${icon('ChevronDown')}</button>
      ${days?'<button type="button" class="month">'+(month+1)+'月'+icon('ChevronDown')+'</button>':''}</div>
      <button type="button" class="next" aria-label="下一组" ${canMove(1)?'':'disabled'}>${icon('ChevronRight')}</button></div>
      ${days?'<div class="week">'+Array.from('一二三四五六日',d=>'<span>'+d+'</span>').join('')+'</div>':''}
      <div class="cal-grid ${days?'days':'periods'}"></div>
      <div class="cal-foot"><button type="button" class="clear-date" ${field.required?'disabled':''}>清除</button>
      <button type="button" class="today" ${inRange(now)?'':'disabled'}>今天</button></div>`;
    const find=s=>panel.querySelector(s),grid=find('.cal-grid');
    find('.year').onclick=()=>{mode=years?'days':'years';draw()};
    if(days)find('.month').onclick=()=>{mode='months';draw()};
    for(const n of [-1,1]){
      find(n===-1?'.prev':'.next').onclick=()=>{
        if(days){
          year+=Math.floor((month+n)/12);
          month=(month+n+12)%12;
        }else year=Math.max(1,Math.min(9999,year+n*(years?12:1)));
        draw();
      };
    }
    find('.today').onclick=()=>commitChoice(now);
    find('.clear-date').onclick=()=>commitChoice('');
    function cell(text,key,active,action){
      const b=document.createElement('button');
      b.type='button'; b.textContent=text;
      b.disabled=!inRange(key);
      b.setAttribute('aria-label',key);
      b.setAttribute('aria-pressed',String(active));
      if(active)b.className='chosen';
      if(key===now)b.setAttribute('aria-current','date');
      b.onclick=action;grid.append(b);
    }
    if(days){
      const d=new Date(first+'-01T00:00:00Z');
      const offset=(d.getUTCDay()+6)%7;
      for(let j=0;j<offset;j++)grid.append(document.createElement('span'));
      for(let day=1;d.getUTCMonth()===month;day++,d.setUTCDate(day)){
        const key=first+'-'+pad(day);
        cell(day,key,key===selected,()=>commitChoice(key));
      }
    }else for(let j=0;j<12;j++){
      const y=start+j;
      if(years)cell(y,String(y).padStart(4,'0'),year===y,()=>{year=y;mode='months';draw()});
      else cell((j+1)+'月',monthKey(year,j),j===month,()=>{month=j;mode='days';draw()});
    }
    placePicker();
    const target=find('.chosen:enabled')||find('[aria-current]:enabled')||find('.cal-grid button:enabled')||find('.year');
    target.focus({preventScroll:true});
  }
  draw();
}
document.addEventListener('pointerdown',e=>{
  if(picker&&!picker.panel.contains(e.target)&&!picker.trigger.contains(e.target))closePicker(false);
},true);
document.addEventListener('keydown',e=>{
  if(!picker)return;
  if(e.key==='Escape'){e.preventDefault();closePicker();return}
  const {panel}=picker;
  if(e.key==='Tab'){
    if(panel.matches('.choices')){closePicker();return}
    const day=panel.querySelector('.cal-grid button:focus, .cal-grid button[data-stop]')||panel.querySelector('.cal-grid button:enabled');
    const stops=[...panel.querySelectorAll('button:enabled')].filter(b=>!b.closest('.cal-grid')||b===day);
    if(day)day.dataset.stop='true';
    const index=stops.indexOf(document.activeElement)+(e.shiftKey?-1:1);
    if(!stops[index]){closePicker();return}
    e.preventDefault();
    stops[index].focus({preventScroll:true});
    return;
  }
  const list=[...panel.querySelectorAll('.cal-grid button:enabled, .choices > button:enabled')];
  const cols=panel.querySelector('.days')?7:panel.querySelector('.periods')?3:1;
  const delta={ArrowDown:cols,ArrowUp:-cols,ArrowLeft:-1,ArrowRight:1}[e.key];
  if(delta&&list.length){
    e.preventDefault();
    panel.querySelector('[data-stop]')?.removeAttribute('data-stop');
    list[Math.max(0,Math.min(list.length-1,list.indexOf(e.target)+delta))].focus({preventScroll:true});
    if(cols===1)document.activeElement.scrollIntoView({block:'nearest'});
  }
});
window.addEventListener('resize',placePicker);
document.addEventListener('scroll',e=>{
  if(picker&&e.target===modal)closePicker(false);
},true);
