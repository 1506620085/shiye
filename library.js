// 演示数据。封面编号对应 assets/covers，p 为 PDF，i 为图片页，v 为视频。
const categories = [
  ['厨房电器','CookingPot'], ['生活电器','WashingMachine'], ['数码设备','Camera'],
  ['影音娱乐','Headphones'], ['工具器材','Wrench'], ['其他','Box']
];
const samples = [
  [1,'意式半自动咖啡机','德龙','ECOV311',0,'piv',true],
  [2,'扫地机器人','石头','S8 Pro Ultra',1,'pv'],
  [3,'微单相机','富士','X-T5',2,'pi'],
  [6,'无线降噪耳机','索尼','WH-1000XM5',3,'iv',true],
  [5,'滚筒洗衣机','海尔','EG100MATE',1,'pi'],
  [4,'空气炸锅','飞利浦','HD9252',0,'pv',true],
  [9,'充电式电钻','博世','GSR 120-LI',4,'i'],
  [7,'复古电热水壶','摩飞','MR6090',0,'pi'],
  [10,'智能电饭煲','米家','MFB2BM',0,'p'],
  [8,'桌面循环扇','舒乐氏','AFT-M03',1,'iv'],
  [12,'家用投影仪','极米','H6',3,'pv'],
  [11,'智能音箱','小米','Sound',3,'p']
];

function createLibrary() {
  const items=samples.map(([id,name,brand,model,category,types,fav],index)=>{
    const files = [];
    if(types.includes('p')) files.push({name:'说明书库使用指南.pdf',type:'pdf',src:'output/pdf/guide.pdf'});
    if(types.includes('i')) for(let i=1;i<=3;i++) files.push({name:'第 '+i+' 页.jpg',type:'photo',src:'assets/demo/page-'+i+'.jpg'});
    if(types.includes('v')) files.push({name:'说明书库操作演示.mp4',type:'video',src:'assets/demo/demo.mp4'});
    return {id,name,brand,model,category,fav:!!fav,cover:'assets/covers/'+id+'.webp',files,added:100-index,seen:0};
  });
  return {categories:categories.map(([name,icon],id)=>({name,icon,id})),items,view:'grid',next:1000};
}

// 本地原型存储适配器。元数据保存文件键，File 单独存放，翻页或收藏无需重写视频。
const storage = {
  db:null, memory:new Map(),
  async load() {
    try {
      const request=indexedDB.open('shiye-prototype-v1',1);
      request.onupgradeneeded=()=>request.result.createObjectStore('data');
      this.db=await this.result(request);
      return (await this.get('library')) || createLibrary();
    } catch(e) {
      this.db=null;
      return createLibrary();
    }
  },
  result(request) {
    return new Promise((resolve,reject)=>{
      request.onsuccess=()=>resolve(request.result);
      request.onerror=()=>reject(request.error);
    });
  },
  async get(key) {
    if(!this.db) return this.memory.get(key);
    return this.result(this.db.transaction('data').objectStore('data').get(key));
  },
  async save(state,uploads=[],remove=[]) {
    if(!this.db) {
      for(const [key,file] of uploads) this.memory.set(key,file);
      for(const key of remove) this.memory.delete(key);
      return;
    }
    const tx=this.db.transaction('data','readwrite'),store=tx.objectStore('data');
    const done=new Promise((resolve,reject)=>{
      tx.oncomplete=resolve;
      tx.onabort=()=>reject(tx.error);
    });
    store.put(state,'library');
    for(const [key,file] of uploads) store.put(file,key);
    for(const key of remove) store.delete(key);
    await done;
  }
};

const coverColors=[
  'f4dcc1 e5ccab','c4d2bd b6c6b0','c5d4e7 b9c9dc','f8d0b9 e6bda6',
  'c6d3e1 b6c7d7','d3c8e2 cabedb','f9e5c0 ecd6ae','cce4d5 bcd4c3',
  'c9d6e7 bdcbdb','f1dfca e3ceb5','cedfc8 bfd1b9','f9d7c3 edc7b1'
];
