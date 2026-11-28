/* Browser checks with a deliberately simulated Android bridge, never a live account. */
const {chromium}=require('playwright');
const {pathToFileURL}=require('node:url');
const path=require('node:path'), fs=require('node:fs'), assert=require('node:assert/strict');
const url=pathToFileURL(path.resolve('app/src/main/assets/studio.html')).href;
const out=path.resolve('test-results');
fs.mkdirSync(out,{recursive:true});
(async()=>{
 const browser=await chromium.launch({headless:true});
 try{
  for(const [name,width,height] of [['desktop',1440,900],['mobile',390,844]]){
   const page=await browser.newPage({viewport:{width,height},deviceScaleFactor:1});
   let errors=[];page.on('pageerror',e=>errors.push(e.message));
   await page.goto(url);await page.locator('#view-hq').waitFor({state:'visible'});
   assert.equal(await page.locator('#total').textContent(),'—');
   assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),true,name+' overflow');
   await page.screenshot({path:path.join(out,'HQ-'+name+'.png'),fullPage:true});
   await page.locator('#brief').fill('Элитный сайт для кофейни');
   assert.match(await page.locator('#compiled').textContent(),/Элитный сайт для кофейни/);
   await page.locator('[data-type="app"]').click();
   assert.match(await page.locator('#compiled').textContent(),/Мобильное приложение/);
   await page.locator('#start').click();
   assert.match(await page.locator('#toast').textContent(),/APK/);
   for(const tab of ['projects','agent','factory','archive','settings','hq']){
    await page.locator('[data-view="'+tab+'"]').click();assert.equal(await page.locator('#view-'+tab).isVisible(),true);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),true,name+' '+tab+' overflow');
   }
   assert.deepEqual(errors,[]);await page.close();
  }
  const page=await browser.newPage({viewport:{width:390,height:844}});
  let errors=[];page.on('pageerror',e=>errors.push(e.message));page.on('dialog',d=>d.accept());
  await page.addInitScript(()=>{
   const id='9c63a1ea-a3c4-4fa8-81bf-32acbd2a4d29';
   const testJob={id,title:'Тестовый проект',status:'completed',completed:2,rounds:2,brief_exists:true,report_exists:true,result:'TEST ONLY'};
   window.calls=[];
   window.OSMANXEngine={request(raw){const q=JSON.parse(raw);window.calls.push(q.action);let r;
    if(q.action==='health')r={chatgpt_login:true};
    else if(q.action==='list')r={jobs:[testJob],metrics:{total:1,active:0,completed:1,iterations:2}};
    else if(q.action==='start')r={...testJob,status:'running',completed:0,rounds:2,brief_exists:false,report_exists:false,result:''};
    else if(q.action==='stop')r={...testJob,status:'stopped',stop_requested:true};
    else if(q.action==='export')r={message:'TEST ONLY'};
    else r=testJob;
    setTimeout(()=>window.engineReply({...r,action:q.action}),5);
   },copy(){},cloud(){},close(){}};
  });
  await page.goto(url);
  await page.evaluate(()=>window.engineInit({origin:'https://test.invalid',secret:'x'.repeat(32),agents:[{name:'Фабрика сайтов',task:'Сайт кофейни'}]}));
  await page.waitForFunction(()=>document.getElementById('total').textContent==='1');
  await page.locator('#brief').fill('Сайт кофейни');await page.locator('[data-view="factory"]').click();await page.locator('#rounds').fill('2');await page.locator('[data-view="hq"]').click();await page.locator('#start').click();
  await page.waitForFunction(()=>document.getElementById('state').textContent.includes('Исполняется'));
  await page.waitForFunction(()=>!document.getElementById('stop').disabled);
  await page.locator('#stop').click();
  await page.waitForFunction(()=>document.getElementById('state').textContent==='Остановлено');
  await page.locator('[data-view="archive"]').click();
  await page.waitForFunction(()=>document.querySelector('#archiveList .record'));
  await page.locator('#archiveList .record').first().click();
  await page.waitForFunction(()=>document.getElementById('result').textContent==='TEST ONLY');
  await page.waitForFunction(()=>!document.getElementById('export').disabled);
  await page.locator('#export').click();
  await page.waitForFunction(()=>window.calls.includes('export'));
  assert.deepEqual(errors,[]);
  console.log('HQ browser tests: responsive navigation, prompt, offline truthfulness, mocked health/start/stop/history/archive PASS');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exit(1)});
