const $=s=>document.querySelector(s);
const modal=$('#modal'), popup=$('#popup'),search=$('#search');
const types={pdf:['PDF','FileText'],photo:['图片','Image'],video:['视频','Video']};
const nav={all:['全部说明书','LibraryBig'],fav:['我的收藏','Star'],recent:['最近查看','History']};
const sorts={added:'最近添加',name:'名称排序',seen:'最近查看'};
let db, section='all', format='all', sort='added', current, editor, noticeTimer, revision=0;
const esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const icon=(name,cl='')=>`<svg class="icon ${cl}" viewBox="0 0 24 24" aria-hidden="true">${shapes[name]}</svg>`;
const button=(action,symbol,label='',cls='',title='')=>`<button type="button" data-act="${action}" class="${cls}" ${title?'title="'+esc(title)+'" aria-label="'+esc(title)+'"':''}>${symbol?icon(symbol):''}${esc(label)}</button>`;
const itemById=id=>db.items.find(i=>i.id===Number(id));
const catName=id=>db.categories.find(c=>c.id===id)?.name||'未分类';
const metadata=i=>[i.brand,i.model].filter(Boolean).join('  ·  ')||catName(i.category);
const normalize=s=>s.toLowerCase().replace(/[\s_-]/g,'');
const filesOf=(i,type)=>i.files.filter(f=>f.type===type);
const coverURLs=new Map();
async function resolveSource(file,cache){
  if(typeof file==='string') return file;
  if(file.src) return file.src;
  if(!cache.has(file.key)){
    const blob=await storage.get(file.key);
    if(!blob) throw Error('找不到文件');
    if(!cache.has(file.key)) cache.set(file.key,URL.createObjectURL(blob));
  }
  return cache.get(file.key);
}
function revoke(cache) {
  for(const url of cache.values()) URL.revokeObjectURL(url);
  cache.clear();
}
function notify(msg){
  clearTimeout(noticeTimer);
  const t=$('#toast');
  (modal.open?modal:document.body).append(t);
  t.textContent=msg;t.classList.add('show');
  noticeTimer=setTimeout(()=>t.classList.remove('show'),2400);
}
async function update(change,uploads=[],remove=[]){
  const next=structuredClone(db);
  change(next);
  try { await storage.save(next,uploads,remove); }
  catch { notify('保存失败，请检查浏览器存储空间');return false }
  db=next;
  render();
  return true;
}
function filtered(){
  const words=search.value.trim().toLowerCase().split(/\s+/).map(normalize);
  const rows=db.items.filter(i=>{
    if(section==='fav'&&!i.fav||section==='recent'&&!i.seen||section.startsWith('cat')&&section!=='cat'+i.category) return false;
    if(format!=='all'&&!filesOf(i,format).length) return false;
    const text=normalize([i.name,i.brand,i.model,catName(i.category),i.notes,...i.files.filter(f=>f.key).map(f=>f.name)].join('|'));
    return words.every(w=>text.includes(w));
  });
  return rows.sort((a,b)=>sort==='name'?a.name.localeCompare(b.name,'zh-CN'):b[sort]-a[sort]||b.added-a.added);
}
function navItem(id,name,symbol,n){
  return `<button data-act="go:${id}" class="${section===id?'active':''}">${icon(symbol)}<span>${esc(name)}</span><small>${n??''}</small></button>`;
}
function render(){
  $('#nav').innerHTML=Object.entries(nav).map(([key,[name,symbol]])=>navItem(key,name,symbol,key==='all'?db.items.length:key==='fav'?db.items.filter(i=>i.fav).length:null)).join('');
  $('#categories').innerHTML=db.categories.map(c=>navItem('cat'+c.id,c.name,c.icon,db.items.filter(i=>i.category===c.id).length)).join('');
  $('#status').textContent=storage.db?'本地演示模式':'临时演示模式';
  drawShelf();
}
function card(i){
  const tag=Object.entries(types).map(([k,[label,symbol]])=>{
    const n=filesOf(i,k).length;
    return n?button('view:'+i.id+':'+k,symbol,label+(k==='photo'?' '+n+'张':n>1?' '+n:''),'tag '+k,'查看'+label):'';
  }).join('');
  const badge=lifeBadge(i),list=db.view==='list';
  return `<article class="card" data-act="view:${i.id}" tabindex="0" aria-label="查看${esc(i.name)}">
    <div class="cover ${typeof i.cover==='string'?'sample':''}">${i.cover?'<img alt="">':icon(db.categories.find(c=>c.id===i.category)?.icon||'BookOpen')}${list?'':badge}</div>
    ${button('star:'+i.id,'Star','','favorite'+(i.fav?' on':''),i.fav?'取消收藏':'添加收藏')}
    <div class="info">
      <div class="card-title"><h3 class="truncate" title="${esc(i.name)}">${esc(i.name)}</h3>${button('more:'+i.id,'Ellipsis','','more','更多操作')}</div>
      <p class="meta"><span class="truncate">${esc(metadata(i))}</span>${list?badge:''}</p><div class="tags">${tag}</div>
    </div>
  </article>`;
}
function drawShelf(){
  const version=++revision,items=filtered(),name=nav[section]?.[0]||catName(Number(section.slice(3)));
  $('#section-title').textContent=search.value.trim()?(section==='all'?'搜索结果':name+' · 搜索结果'):name;
  $('#count').textContent=items.length;
  $('kbd').hidden=!!search.value;
  $('[data-act="clear"]').hidden=!search.value;
  $('[data-act="formats"] span').textContent=types[format]?.[0]||'全部格式';
  $('[data-act="sort"] span').textContent=sorts[sort];
  for(const b of document.querySelectorAll('.switch button')){
    b.classList.toggle('active',b.dataset.act===db.view);
    b.setAttribute('aria-pressed',b.dataset.act===db.view);
  }
  const shelf=$('#shelf');
  shelf.className=db.view;
  if(!items.length){
    const filtered=search.value||format!=='all',fav=section==='fav',recent=section==='recent';
    const title=filtered?'没有找到匹配的说明书':fav?'还没有收藏':recent?'还没有浏览记录':'这里还没有说明书';
    const tip=filtered?'试试更短的关键词，或清除格式筛选。':fav?'点击卡片上的星星，把常用说明书放在这里。':recent?'打开过的说明书会出现在这里。':'添加第一份资料，方便下次查找。';
    shelf.innerHTML=`<div class="empty">${icon(filtered?'SearchX':fav?'Star':recent?'History':'BookOpen')}<h3>${title}</h3><p>${tip}</p>${filtered?button('reset',null,'清除筛选','btn outline'):fav||recent?button('go:all',null,'浏览全部说明书','btn outline'):button('new','Plus','添加说明书','btn primary')}</div>`;
    return;
  }
  shelf.innerHTML=items.map(card).join('');
  items.forEach(async(i,k)=>{
    if(!i.cover)return;
    const cover=shelf.children[k].querySelector('.cover');
    try{
      const url=await resolveSource(i.cover,coverURLs);
      if(version!==revision)return;
      cover.querySelector('img').src=url;
      if(typeof i.cover==='string') {
        const [left,right]=coverColors[i.id-1].split(' ');
        cover.style.setProperty('--left','#'+left);
        cover.style.setProperty('--right','#'+right);
      }
    }catch{cover.querySelector('img')?.remove();cover.insertAdjacentHTML('afterbegin',icon('Image'))}
  });
}
function menu(anchor,rows){
  const old=popup.dataset.anchor;
  if(!popup.hidden&&old===anchor.dataset.act){popup.hidden=true;return}
  popup.dataset.anchor=anchor.dataset.act;
  popup.innerHTML=rows.map(([action,symbol,label,active,cls])=>`<button data-act="${action}" class="${active?'active':cls||''}">${symbol?icon(symbol):''}${esc(label)}${active?icon('Check','end'):''}</button>`).join('');
  popup.hidden=false;
  const rect=anchor.getBoundingClientRect();
  popup.style.left=Math.max(8,Math.min(innerWidth-popup.offsetWidth-8,rect.right-popup.offsetWidth))+'px';
  const top=rect.bottom+popup.offsetHeight+8>innerHeight?rect.top-popup.offsetHeight-6:rect.bottom+6;
  popup.style.top=Math.max(8,top)+'px';
}
function reflectMenu(){
  for(const b of document.querySelectorAll('.controls .select')){
    b.setAttribute('aria-expanded',String(!popup.hidden&&popup.dataset.anchor===b.dataset.act));
  }
}
new MutationObserver(reflectMenu).observe(popup,{attributes:true,attributeFilter:['hidden','data-anchor']});
reflectMenu();
function go(id){
  section=id;sort=id==='recent'?'seen':'added';format='all';search.value='';
  document.body.classList.remove('nav-open');
  render();window.scrollTo(0,0);
}
function handleAction(el){
  const [act,a,b]=el.dataset.act.split(':');
  const i=itemById(a);
  switch(act){
    case 'nav':document.body.classList.toggle('nav-open');break;
    case 'go':go(a);break;
    case 'clear':search.value='';drawShelf();search.focus();break;
    case 'reset':format='all';search.value='';drawShelf();break;
    case 'grid':case 'list':update(d=>d.view=act);break;
    case 'star':update(d=>d.items.find(x=>x.id===i.id).fav=!i.fav);break;
    case 'more':menu(el,[['edit:'+a,'Pencil','编辑说明书'],['life:'+a,i.retired?'RefreshCw':'Clock3',i.retired?'恢复在役':'设为退役'],['star:'+a,'Star',i.fav?'取消收藏':'添加收藏'],['delete:'+a,'Trash2','删除说明书',false,'danger']]);break;
    case 'formats':menu(el,[['format:all','FolderOpen','全部格式',format==='all'],...Object.entries(types).map(([k,[label,symbol]])=>['format:'+k,symbol,label,format===k])]);break;
    case 'sort':menu(el,Object.entries(sorts).map(([k,label])=>['order:'+k,null,label,k===sort]));break;
    case 'format':format=a;drawShelf();break;
    case 'order':sort=a;drawShelf();break;
    case 'storage':storageDialog();break;
    case 'life':changeLife(i);break;
    case 'categories':categoryDialog();break;
    case 'new':case 'edit':editDialog(i);break;
    case 'view':openItem(i,b);break;
    case 'close':closeDialog();break;
    case 'delete':confirmDelete(i);break;
    default:dialogAction(act,a,b);
  }
}
document.addEventListener('click',e=>{
  const el=e.target.closest('[data-act]');
  if(!el||!['formats','sort','more'].includes(el.dataset.act.split(':')[0])) popup.hidden=true;
  if(el) handleAction(el);
});
search.addEventListener('input',drawShelf);
window.addEventListener('resize',()=>popup.hidden=true);
document.addEventListener('scroll',e=>{if(e.target!==popup)popup.hidden=true},true);
document.addEventListener('keydown',e=>{
  if(e.key==='Escape'){
    popup.hidden=true;
    if(!modal.open)document.body.classList.remove('nav-open');
  }
  if(e.target.matches('input,textarea,select'))return;
  if(e.key==='/'&&!modal.open){ e.preventDefault();search.focus(); }
  if(e.key==='Enter'&&e.target.matches('.card')) e.target.click();
  if(current&&current.type==='photo'&&['ArrowLeft','ArrowRight'].includes(e.key)) changePage(e.key==='ArrowLeft'?-1:1);
});
async function init(){
  document.querySelectorAll('[data-icon]').forEach(el=>el.innerHTML=icon(el.dataset.icon));
  db=await storage.load();
  render();
}
init();

// 对话框的临时文件地址只在本次打开期间有效。
const temporary=new Map();
function clearDialog(){
  closePicker(false);
  const toast=$('#toast');
  if(toast) document.body.append(toast);
  modal.querySelector('video')?.pause();
  modal.replaceChildren();
  current=null; editor=null; revoke(temporary);
}
function closeDialog(){modal.close();clearDialog()}
modal.addEventListener('cancel',e=>{ e.preventDefault();if(!closePicker())closeDialog() });
modal.addEventListener('click',e=>{
  if(e.target!==modal||editor)return;
  const r=modal.getBoundingClientRect();
  if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)closeDialog();
});
function showDialog(title,body,cls='',subtitle=''){
  document.body.classList.remove('nav-open');
  clearDialog();
  modal.className=cls;
  modal.innerHTML=`<header class="dialog-top"><div><h2 id="dialog-title">${esc(title)}</h2>${subtitle?'<p>'+esc(subtitle)+'</p>':''}</div>${button('close','X','','square','关闭')}</header>${body}`;
  if(!modal.open)modal.showModal();
  modal.scrollTop=0;
}
function storageDialog(){
  const userFiles=db.items.flatMap(i=>[...i.files,i.cover]).filter(f=>f?.key);
  const size=userFiles.reduce((s,f)=>s+f.size,0);
  showDialog('存储信息',`<div class="content">
    <div class="callout">${icon('HardDrive')}<div><strong>${storage.db?'浏览器本地存储':'临时存储'}</strong><p>${storage.db?'数据保存在当前浏览器中。清除网站数据会移除已添加的资料，请保留原件。':'浏览器存储不可用。刷新后本次修改会丢失。'}</p></div></div>
    <div class="stat"><span>已添加的文件（含封面）</span><b>${userFiles.length} 个</b></div><div class="stat"><span>文件总大小</span><b>${(size/1048576).toFixed(2)} MB</b></div>
    <div class="stat"><span>RustFS</span><b>未连接</b></div>
    <p class="muted">当前是界面原型，文件不会上传到局域网。不同设备及浏览器间暂不同步。</p>
    <section id="export-panel"></section></div>`);
  mountPrototypeExport($('#export-panel'));
}
function categoryDialog(){
  showDialog('管理分类',`<div class="content"><form id="cat-form" class="row"><input class="field" autofocus required maxlength="16" placeholder="输入新分类名称" aria-label="分类名称"><button type="submit" class="primary btn">添加分类</button></form>
    <div class="icon-picker">${categoryIcons()}</div>
    <div class="cat-list">${db.categories.map(c=>`<div class="row">${button("rename:"+c.id,c.icon,"","square","修改图标")}<span class="grow truncate">${esc(c.name)}</span><small>${db.items.filter(i=>i.category===c.id).length} 份</small>${button('rename:'+c.id,'Pencil','','square','编辑名称与图标')}${button('dropcat:'+c.id,'Trash2','','square danger','移除空分类')}</div>`).join('')}</div>
    <p class="muted">只能移除空分类，至少保留一个分类。</p></div>`);
  const form=$('#cat-form');
  form.onsubmit=async e=>{
    e.preventDefault();
    const id=Number(form.dataset.id),name=form.elements[0].value.trim();
    const icon=form.elements.symbol.value;
    if(!name||db.categories.some(c=>c.name===name&&c.id!==id))return notify('请填写不重复的分类名称');
    if(await update(d=>{
      if(Number.isFinite(id))Object.assign(d.categories.find(c=>c.id===id),{name,icon});
      else d.categories.push({id:d.next++,name,icon});
    }))categoryDialog();
  };
}
const owned=i=>i?[...i.files,i.cover].filter(f=>f?.key).map(f=>f.key):[];
function confirmDelete(i){
  showDialog('删除说明书',`<div class="content"><p>确定从说明书库中删除「${esc(i.name)}」及其全部资料？此操作无法撤销，原始文件不受影响。</p></div>
    <div class="actions">${button('close',null,'取消','btn outline')}${button('remove:'+i.id,'Trash2','确认删除','btn red')}</div>`);
}
async function openItem(i,type){
  const initial=type||(format!=='all'?format:i.files[0].type);
  showDialog(i.name,`<div class="reader-bar"><div class="tabs"></div>
    <div class="row">${button('edit:'+i.id,'Pencil','','square','编辑说明书')}<a id="download" class="square" title="下载当前文件" aria-label="下载当前文件">${icon('Download')}</a></div></div>
    <div id="stage"></div><div id="pager"></div>`, 'reader', [metadata(i),catName(i.category),...lifeDetails(i)].filter((v,k,arr)=>arr.indexOf(v)===k).join('  /  '));
  current={item:i,type:initial,position:{pdf:0,photo:0,video:0},zoom:1};
  displayFile();
  await update(d=>d.items.find(x=>x.id===i.id).seen=Date.now());
}
function changePage(delta){
  const {item,type,position}=current;
  const n=position[type]+delta;
  if(n>=0&&n<filesOf(item,type).length){position[type]=n;current.zoom=1;displayFile()}
}
async function displayFile(){
  const {item,type,position}=current;
  const files=filesOf(item,type), n=position[type], file=files[n];
  const stage=$('#stage'),pager=$('#pager'),download=$('#download');
  const token=current.token=Symbol();
  $('.tabs').innerHTML=Object.entries(types).map(([k,[label,symbol]])=>{
    const count=filesOf(item,k).length;
    return count?button('tab:'+k,symbol,label+(count>1?' '+count:''),k===type?'active':''):'';
  }).join('');
  stage.innerHTML='<p>加载中…</p>';
  download.removeAttribute('href');
  const sample=file.src?'<span class="demo-label">演示资料</span>':'';
  pager.innerHTML=`<div class="row file-info">${sample}<span class="truncate">${esc(file.name)}</span></div>
    ${files.length>1?`<div class="row pages">${button('prev','ChevronLeft','','square','上一页')}<span>${n+1} / ${files.length}</span>${button('next','ChevronRight','','square','下一页')}</div>`:''}
    ${type==='photo'?`<div class="row zoom">${button('smaller','ZoomOut','','square','缩小')}${button('actual',null,'100%','','重置缩放')}${button('larger','ZoomIn','','square','放大')}</div>`:''}`;
  if(files.length>1){
    $('[data-act="prev"]').disabled=!n;
    $('[data-act="next"]').disabled=n===files.length-1;
  }
  try{
    const url=await resolveSource(file,temporary);
    if(current?.token!==token)return;
    download.href=url;download.download=file.name;
    if(type==='photo'){
      stage.innerHTML=`<div id="paper"><img src="${url}" alt="第 ${n+1} 页"></div><div class="thumbs"></div>`;
      files.forEach(async(f,k)=>{
        const thumb=document.createElement('button');
        thumb.dataset.act='page:'+k;
        thumb.title='第 '+(k+1)+' 页';
        thumb.className=n===k?'active':'';
        $('.thumbs').append(thumb);
        try{thumb.innerHTML='<img alt="'+(k+1)+'" src="'+await resolveSource(f,temporary)+'">'}catch{thumb.textContent=k+1}
      });
      $('.thumbs .active').scrollIntoView({block:'nearest',inline:'nearest'});
      let start;
      $('#paper').ontouchstart=e=>{start=e.touches[0].clientX};
      $('#paper').ontouchend=e=>{
        const delta=start-e.changedTouches[0].clientX;
        if(current.zoom===1&&Math.abs(delta)>70)changePage(delta>0?1:-1);
      };
    }else if(type==='video'){
      stage.innerHTML='<video controls playsinline preload="metadata" src="'+url+'"></video>';
      stage.querySelector('video').onerror=()=>stage.textContent='浏览器无法播放该视频，请下载后打开。';
    }else{
      stage.innerHTML='<iframe title="PDF 预览" src="'+url+'#view=FitH&navpanes=0"></iframe>';
      if(innerWidth<=760||!navigator.pdfViewerEnabled) pager.insertAdjacentHTML('beforeend','<a class="btn outline" href="'+url+'" target="_blank" rel="noopener">单独打开</a>');
    }
  }catch{ if(current?.token===token) stage.textContent='文件加载失败，请重新添加该资料。' }
}
function zoomPhoto(action){
  current.zoom=action==='actual'?1:Math.max(.5,Math.min(4,current.zoom+(action==='larger'?.25:-.25)));
  const value=current.zoom*100+'%';
  $('#paper img').style.width=value;$('#paper img').style.height=value;
  $('[data-act="actual"]').textContent=value;
}


const photoTypes='image/jpeg,image/png,image/webp,image/avif,image/gif';
function editDialog(i){
  const category=i?.category??(section.startsWith('cat')?Number(section.slice(3)):db.categories[0].id);
  showDialog(i?'编辑说明书':'添加说明书',`<form id="edit"><div class="content">
    <div class="form-grid">
      <label>物品名称 <em>*</em><input class="field" name="title" required autofocus maxlength="64" placeholder="例如，意式咖啡机" value="${esc(i?.name)}"></label>
      <label>物品分类<select name="category" class="field">${db.categories.map(c=>`<option value="${c.id}" ${category===c.id?'selected':''}>${esc(c.name)}</option>`).join('')}</select></label>
      <label>品牌<input class="field" name="brand" maxlength="48" placeholder="选填" value="${esc(i?.brand)}"></label>
      <label>型号<input class="field" name="model" maxlength="64" placeholder="选填" value="${esc(i?.model)}"></label>
    </div>
    ${lifeFields(i)}
    <div class="row cover-edit"><div id="new-cover"></div><div class="grow"><b>物品封面</b><p class="muted">可选，留空时优先使用第一张图片</p></div>
      <input type="file" id="cover-input" hidden accept="${photoTypes}">${button('pickcover',null,'选择图片','btn outline')}${button('nocover','X','','square','清除封面')}</div>
    <b>说明资料 <em>*</em></b>
    <input type="file" hidden id="upload" multiple accept="application/pdf,${photoTypes},video/*">
    <button type="button" id="drop" data-act="upload">${icon('CloudUpload')}<span>点击选择或拖放文件到这里</span><small>PDF、图片、视频，可多选或分次添加</small></button>
    <div id="files"></div>
    <p class="muted">图片按下方顺序翻页，可用箭头调整。文件仅保存在当前浏览器。</p>
    </div>
    <div class="actions">${button('close',null,'取消','btn outline')}<button type="submit" class="primary btn">保存说明书</button></div></form>`,'edit-dialog');
  editor={original:i,files:i?[...i.files]:[],cover:i?.autoCover?null:i?.cover,uploads:new Map()};
  drawFiles();
  bindLife($('#edit'));
  $('#edit').onsubmit=saveEntry;
  $('#cover-input').onchange=e=>addFiles(e.target.files,true);
  $('#upload').onchange=e=>addFiles(e.target.files,false);
  const drop=$('#drop');
  drop.ondragover=e=>{e.preventDefault();drop.classList.add('drag')};
  drop.ondragleave=()=>drop.classList.remove('drag');
  drop.ondrop=e=>{e.preventDefault();drop.classList.remove('drag');addFiles(e.dataTransfer.files,false)};
}
function addFiles(files,cover){
  let invalid=0;
  for(const file of files){
    const type=photoTypes.split(',').includes(file.type)?'photo':file.type==='application/pdf'?'pdf':file.type.startsWith('video/')?'video':null;
    if(!type||!file.size||cover&&type!=='photo'){invalid++;continue}
    const key='file-'+Date.now()+'-'+Math.random().toString(36).slice(2);
    editor.uploads.set(key,file);
    const record={key,name:file.name,type,size:file.size};
    if(cover)editor.cover=record;
    else editor.files.push(record);
  }
  if(invalid)notify('已跳过 '+invalid+' 个不支持的文件');
  $('#cover-input').value='';$('#upload').value='';
  drawFiles();
}
function drawFiles(){
  const {files,cover,uploads}=editor;
  $('#files').innerHTML=files.map((f,k)=>{
    const group=filesOf(editor,f.type);
    return `<div class="row file-row">
      ${f.type==='photo'?'<img alt="" data-thumb="'+k+'">':icon(types[f.type][1])}
      <small>${types[f.type][0]} ${group.indexOf(f)+1}</small><span class="truncate grow" title="${esc(f.name)}">${esc(f.name)}</span>
      ${button('up:'+k,'ArrowUp','','square','上移')}${button('down:'+k,'ArrowDown','','square','下移')}${button('drop:'+k,'X','','square danger','移除文件')}</div>`;
  }).join('');
  const showImage=async(el,f)=>{
    if(uploads.has(f.key)&&!temporary.has(f.key))temporary.set(f.key,URL.createObjectURL(uploads.get(f.key)));
    try{el.src=await resolveSource(f,temporary)}catch{el.alt='无图'}
  };
  $('#new-cover').innerHTML=cover?'<img alt="封面">':icon('Image');
  $('[data-act="nocover"]').hidden=!cover;
  if(cover)showImage($('#new-cover img'),cover);
  for(const img of document.querySelectorAll('[data-thumb]'))showImage(img,files[img.dataset.thumb]);
  if(files.length){
    $('[data-act="up:0"]').disabled=true;
    $('[data-act="down:'+(files.length-1)+'"]').disabled=true;
  }
}
async function saveEntry(e){
  e.preventDefault();
  const form=new FormData(e.target), name=form.get('title').trim();
  if(!name)return notify('请填写物品名称');
  if(!editor.files.length)return notify('请至少添加一份说明资料');
  const {original,cover,files,uploads}=editor;
  const record={...lifeData(e.target),id:original?.id??db.next,name,brand:form.get('brand').trim(),model:form.get('model').trim(),category:Number(form.get('category')),cover:cover||files.find(f=>f.type==='photo'),autoCover:!cover,files,added:original?.added||Date.now(),seen:original?.seen||0,fav:original?.fav||false};
  const keep=new Set(owned(record)), remove=owned(original).filter(key=>!keep.has(key));
  e.submitter?.setAttribute('disabled','');
  const ok=await update(d=>{
    if(original)d.items[d.items.findIndex(i=>i.id===record.id)]=record;
    else{d.items.unshift(record);d.next++}
  },[...uploads].filter(([key])=>keep.has(key)),remove);
  if(!ok){e.submitter?.removeAttribute('disabled');return}
  remove.forEach(k=>{URL.revokeObjectURL(coverURLs.get(k));coverURLs.delete(k)});
  closeDialog();
  if(!original)go(section==='cat'+record.category?section:'all');
  notify(original?'已保存修改':'已添加说明书');
}
async function dialogAction(act,a){
  const k=Number(a);
  switch(act){
    case 'rename':{
      const form=$('#cat-form');
      form.dataset.id=k;
      form.elements[0].value=catName(k);form.elements[0].select();form.elements[1].textContent='保存分类';
      form.elements.symbol.value=db.categories.find(c=>c.id===k).icon;
      modal.scrollTop=0;
      break;
    }
    case 'dropcat':
      if(db.categories.length===1||db.items.some(i=>i.category===k))return notify('请保留至少一个分类，且只能移除空分类');
      if(await update(d=>d.categories=d.categories.filter(c=>c.id!==k))){
        if(section==='cat'+k)go('all');
        categoryDialog();
      }
      break;
    case 'remove':{
      const remove=owned(itemById(k));
      if(await update(d=>d.items=d.items.filter(i=>i.id!==k),[],remove)){
        remove.forEach(key=>{URL.revokeObjectURL(coverURLs.get(key));coverURLs.delete(key)});
        closeDialog();notify('已删除说明书');
      }
      break;
    }
    case 'tab':current.type=a;current.zoom=1;displayFile();break;
    case 'next':case 'prev':changePage(act==='next'?1:-1);break;
    case 'page':changePage(k-current.position.photo);break;
    case 'larger':case 'smaller':case 'actual':zoomPhoto(act);break;
    case 'upload':$('#upload').click();break;
    case 'pickcover':$('#cover-input').click();break;
    case 'nocover':editor.cover=null;drawFiles();break;
    case 'drop':editor.files.splice(k,1);drawFiles();break;
    case 'up':case 'down':{
      const list=editor.files,idx=k+(act==='up'?-1:1);
      if(idx>=0&&idx<list.length){[list[k],list[idx]]=[list[idx],list[k]];drawFiles()}
      break;
    }
  }
}

function categoryIcons(){
  const options={
    Folder:'文件夹',CookingPot:'厨房',WashingMachine:'洗衣机',Camera:'相机',Headphones:'耳机',Wrench:'扳手',Box:'箱子',
    Coffee:'咖啡',Refrigerator:'冰箱',Microwave:'微波炉',Fan:'风扇',AirVent:'空调',Lightbulb:'照明',Plug:'电源',
    Tv:'电视',Laptop:'电脑',Smartphone:'手机',Printer:'打印机',Gamepad2:'游戏',Watch:'手表',Volume2:'音响',
    House:'房屋',Sofa:'家具',Shirt:'衣物',Scissors:'剪刀',Hammer:'工具',Car:'汽车',Bike:'单车',
    HeartPulse:'健康',Baby:'母婴',PawPrint:'宠物',Flower2:'园艺',BookOpen:'书籍',Package:'包裹',Star:'星标'
  };
  return Object.entries(options).map(([key,name])=>
    `<label title="${name}"><input form="cat-form" type="radio" name="symbol" value="${key}" aria-label="${name}" ${key==='Folder'?'checked':''}>${icon(key)}</label>`).join('');
}

// 使用本地日历日期，按日期差计天，避免夏令时影响。
function today(){
  const now=new Date();
  return new Date(now.getTime()-now.getTimezoneOffset()*60000).toISOString().slice(0,10);
}
function service(i){
  const end=i.retired||today();
  if(!i.bought||end<i.bought)return i.retired?'已退役':'在役';
  const days=(Date.parse(end)-Date.parse(i.bought))/86400000;
  return (i.retired?'已退役 · 共服役 ':'已服役 ')+days+' 天';
}
function lifeDetails(i){
  const parts=[service(i)];
  if(i.bought)parts.push('购于 '+i.bought);
  if(i.price!=null&&i.price!=='')parts.push('¥'+Number(i.price).toFixed(2));
  if(i.warranty)parts.push((i.warranty<today()?'已过保 ':'保修至 ')+i.warranty);
  if(i.retired)parts.push(i.retired+' 退役'+(i.reason?' · '+i.reason:''));
  return parts;
}
function lifeBadge(i){
  if(!i.bought&&!i.retired&&!i.warranty)return '';
  const warranty=i.warranty&&!i.retired?(i.warranty<today()?'已过保':'保修中'):'';
  const status=i.bought||i.retired?service(i):warranty;
  return `<span class="life-badge ${i.retired?'ended':''}" title="${esc(lifeDetails(i).join(' / '))}">${icon(i.retired?'History':'Clock3')}<span>${status}</span>${i.bought&&warranty?'<small>'+warranty+'</small>':''}</span>`;
}
function lifeFields(i={},retiring=false){
  const end=i.retired||(retiring?today():'');
  const reasons=['卖出','送人','丢失','损坏报废','以旧换新','闲置','其他'];
  return `<section class="life-fields">
    <div class="row"><b>购买与保修</b><small>选填</small></div>
    <div class="form-grid">
      <label>购买日期<input class="field" name="bought" type="date" value="${esc(i.bought)}" max="${today()}"></label>
      <label>购买价格（元）<input class="field" name="price" type="number" min="0" step="0.01" inputmode="decimal" placeholder="0.00" value="${esc(i.price)}"></label>
      <label>保修到期日期<input class="field" name="warranty" type="date" value="${esc(i.warranty)}"></label>
      <label>使用状态<select class="field" name="life"><option value="active">在役</option><option value="retired" ${end?'selected':''}>已退役</option></select></label>
      <label class="end-field">退役日期<input class="field" name="retired" type="date" max="${today()}" required value="${end||today()}"></label>
      <label class="end-field">退役原因<select class="field" name="reason"><option value="">选填</option>${reasons.map(r=>'<option '+(i.reason===r?'selected':'')+'>'+r+'</option>').join('')}</select></label>
    </div>
    <div class="service-preview">${icon('Clock3')}<span></span></div>
  </section>`;
}
function lifeData(form){
  const f=form.elements,ended=f.life?.value==='retired';
  return {bought:f.bought.value,price:f.price.value,warranty:f.warranty.value,retired:ended?f.retired.value:'',reason:ended?f.reason.value:''};
}
function bindLife(form){
  const f=form.elements;
  function sync(){
    const ended=f.life.value==='retired';
    form.querySelectorAll('.end-field').forEach(el=>el.hidden=!ended);
    f.retired.disabled=f.reason.disabled=!ended;
    f.retired.min=f.warranty.min=f.bought.value;
    const i=lifeData(form);
    const text=f.warranty.validity.rangeUnderflow?'保修到期日不能早于购买日期':
      !f.retired.validity.valid&&ended?'退役日期应在购买日和今天之间':
      !f.bought.validity.valid?'购买日期不能晚于今天':
      !i.bought?'填写购买日期后自动计算服役天数':service(i)+(ended?'，截至 '+i.retired:'，截至今天');
    form.querySelector('.service-preview span').textContent=text;
  }
  form.querySelector('.life-fields').addEventListener('input',sync);
  sync();
  setupPickers(form);
}
function changeLife(i){
  const resume=!!i.retired;
  const info=resume?`<p>上次退役于 ${esc(i.retired)}${i.reason?'（'+esc(i.reason)+'）':''}。恢复后将清除退役日期和原因，按购买日至今天重新计算，包含退役期间。</p><div class="service-preview">${icon('RefreshCw')}恢复后 · ${service({...i,retired:''})}</div>`:lifeFields(i,true);
  showDialog((resume?'恢复在役':'设为退役')+' · '+i.name,`<form id="change-life"><div class="content">${info}</div>
    <div class="actions">${button('close',null,'取消','btn outline')}<button type="submit" class="primary btn">${resume?'确认恢复':'保存状态'}</button></div></form>`);
  const form=$('#change-life');
  if(!resume)bindLife(form);
  form.onsubmit=async e=>{
    e.preventDefault();
    const changes=resume?{retired:'',reason:''}:lifeData(form);
    if(await update(d=>Object.assign(d.items.find(x=>x.id===i.id),changes))){
      closeDialog();notify(changes.retired?'已退役':'已在役');
    }
  };
}

let lastDay=today();
function refreshDay(){
  if(!db||lastDay===today())return;
  lastDay=today();
  drawShelf();
  const form=modal.querySelector('form:has(.life-fields)');
  if(form){
    form.elements.bought.max=form.elements.retired.max=lastDay;
    form.elements.bought.dispatchEvent(new Event('input',{bubbles:true}));
  }
}
setInterval(refreshDay,60000);
document.addEventListener('visibilitychange',refreshDay);

