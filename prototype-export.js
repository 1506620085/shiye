// 仅由原访问地址下的原型调用。只读 data 仓库，不修改物品和文件键。
function mountPrototypeExport(panel) {
  const volumeSize=128*1024*1024;
  function uuid() {
    const a=crypto.getRandomValues(new Uint8Array(16));
    a[6]=(a[6]&15)|64;
    a[8]=(a[8]&63)|128;
    const s=Array.from(a,n=>n.toString(16).padStart(2,'0')).join('');
    return [s.slice(0,8),s.slice(8,12),s.slice(12,16),s.slice(16,20),s.slice(20)].join('-');
  }
  const identity='shiye:export:source:v1';
  let sourceId,unstable=false;
  try {
    sourceId=localStorage.getItem(identity)||uuid();
    localStorage.setItem(identity,sourceId);
  } catch {sourceId=uuid();unstable=true}
  panel.innerHTML='<b>迁移到正式版</b><p class="muted">导出当前浏览器的资料。纯演示物品会跳过，改过的样例将单独标注。请保留原库及全部分卷。</p>'+
    '<label>来源名称<input class="field" maxlength="60" value="我的原型资料库"></label>'+
    '<button class="btn primary" type="button">准备导出</button><p role="status" class="muted"></p><div class="downloads"></div>';
  const button=panel.querySelector('button'),label=panel.querySelector('input');
  const status=panel.querySelector('[role=status]'),downloads=panel.querySelector('.downloads');
  const urls=[];
  let stopped=false;
  function release(){for(const url of urls.splice(0))URL.revokeObjectURL(url)}
  const observer=new MutationObserver(()=>{
    if(!panel.isConnected){stopped=true;release();observer.disconnect()}
  });
  observer.observe(modal,{childList:true,subtree:true});
  function warnIfClosed(){if(stopped)throw new Error('已关闭导出窗口')}
  function offer(name,blob) {
    const link=document.createElement('a');
    link.download=name;
    link.href=URL.createObjectURL(blob);
    urls.push(link.href);
    link.textContent=name+' · '+(blob.size/1048576).toFixed(2)+' MiB';
    link.onclick=()=>link.classList.add('downloaded');
    downloads.append(link);
  }

  button.onclick=async()=>{
    button.disabled=true;
    downloads.replaceChildren();
    release();
    try {
      const source=label.value.trim();
      if(!source)throw new Error('请填写来源名称');
      const library=storage.db?await storage.get('library'):structuredClone(db);
      if(!library?.items||!library.categories)throw new Error('未读到已保存的原型资料，请确认浏览器和访问地址');
      const baseline=createLibrary(),batchId=uuid();
      const manifest={format:'shiye-prototype',version:1,sourceId,source,batchId,
        exportedAt:new Date().toISOString(),volumeSize,volumes:[],categories:library.categories,
        items:[],skipped:[],bytes:0};
      const blobs=[];
      let fragments=[],used=0;
      function flush(){
        if(!used)return;
        const name='shiye-'+batchId+'-'+String(blobs.length+1).padStart(4,'0')+'.shiye';
        blobs.push(new Blob(fragments,{type:'application/octet-stream'}));
        manifest.volumes.push({name,size:used});
        used=0;fragments=[];
      }
      async function capture(f,issues) {
        if(!f?.key){issues.push('没有文件键 · '+(f?.name||'未知文件'));return null}
        const blob=await storage.get(f.key);
        if(!(blob instanceof Blob)||!blob.size){
          issues.push('缺失文件 · '+f.name);return null;
        }
        if(f.size!=null&&blob.size!==f.size)issues.push('原记录长度不符 · '+f.name);
        const hash=sha256.create();
        for(let at=0;at<blob.size;at+=4194304){
          warnIfClosed();
          hash.update(new Uint8Array(await blob.slice(at,at+4194304).arrayBuffer()));
        }
        const file={name:f.name,kind:f.type,size:blob.size,offset:manifest.bytes,digest:hash.hex()};
        for(let at=0;at<blob.size;){
          const count=Math.min(volumeSize-used,blob.size-at);
          fragments.push(blob.slice(at,at+count));
          used+=count;at+=count;
          if(used===volumeSize)flush();
        }
        manifest.bytes+=blob.size;
        return file;
      }
      for(const item of library.items){
        warnIfClosed();
        status.textContent='正在整理 · '+item.name;
        const base=baseline.items.find(i=>i.id===item.id);
        const isSample=!!base&&(item.added===base.added||item.files.some(f=>f.src)||item.cover===base.cover);
        const changed=!base||['name','brand','model','category','fav','cover'].some(k=>base[k]!==item[k])
          ||['bought','warranty','retired','reason','price'].some(k=>item[k]!=null&&item[k]!=='')
          ||item.files.length!==base.files.length||item.files.some((f,n)=>f.key||f.src!==base.files[n]?.src)
          ||library.categories.some(c=>c.id===item.category&&
            (baseline.categories[c.id]?.icon!==c.icon||baseline.categories[c.id]?.name!==c.name));
        if(isSample&&!changed){manifest.skipped.push({id:item.id,name:item.name});continue}
        const issues=[],files=[],omitted=[];
        for(const f of item.files){
          if(!f.key&&f.src&&base?.files.some(b=>b.src===f.src)){omitted.push(f.name);continue}
          const saved=await capture(f,issues);
          if(saved)files.push(saved);
        }
        let cover=null;
        if(item.cover&&!item.autoCover&&item.cover!==base?.cover){
          cover=await capture(item.cover,issues);
        }
        const {id,name,category,brand,model,bought,price,warranty,retired,reason,fav,seen,added}=item;
        manifest.items.push({id,name,category,brand,model,bought,price,warranty,retired,reason,
          fav,seen,added,sample:isSample,omitted,files,cover,issues});
      }
      flush();
      warnIfClosed();
      const json=new Blob([JSON.stringify(manifest,null,2)],{type:'application/json'});
      const pack=[['shiye-'+batchId+'.json',json],...blobs.map((b,i)=>[manifest.volumes[i].name,b])];
      for(const [name,data] of pack)offer(name,data);
      status.textContent='待迁移 '+manifest.items.length+' 件，跳过纯样例 '+manifest.skipped.length+
        ' 件。请下载清单及全部 '+blobs.length+' 个分卷。'+(unstable?'浏览器无法保存来源编号，请保留这份清单以便重试。':'');
      if(window.showDirectoryPicker){
        const save=document.createElement('button');
        save.className='btn outline';save.textContent='全部保存到新文件夹';save.type='button';
        downloads.prepend(save);
        save.onclick=async()=>{
          save.disabled=true;button.disabled=true;
          try {
            const root=await window.showDirectoryPicker({mode:'readwrite'});
            const folder=await root.getDirectoryHandle('shiye-'+uuid(),{create:true});
            for(const [name,data] of pack){
              warnIfClosed();status.textContent='正在保存 '+name;
              const handle=await folder.getFileHandle(name,{create:true});
              const writer=await handle.createWritable();
              await data.stream().pipeTo(writer);
            }
            status.textContent='已保存至 '+folder.name+'，请保留原型库。';
          }catch(e){status.textContent='保存未完成，可重新选择文件夹或逐项下载。'}
          finally{save.disabled=false;button.disabled=false}
        };
      }
    }catch(e){status.textContent='导出未完成 · '+e.message}
    finally{button.disabled=false}
  };
}
