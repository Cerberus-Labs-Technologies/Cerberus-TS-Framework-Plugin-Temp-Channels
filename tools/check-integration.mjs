import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { spawn, execFileSync } from 'node:child_process';
import readline from 'node:readline';
import assert from 'node:assert/strict';
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const [frameworkLib, playwrightModule] = process.argv.slice(2);
assert.ok(frameworkLib && playwrightModule, 'Usage: node tools/check-integration.mjs <framework-lib> <playwright-index.mjs>');
const { chromium, expect } = await import(pathToFileURL(path.resolve(playwrightModule)));
const classes = await fs.mkdtemp(path.join(os.tmpdir(), 'temp-classes-'));
const java = name => process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', name) : name;
const separator = process.platform === 'win32' ? ';' : ':';
execFileSync(java('javac'), ['-cp', path.join(frameworkLib, '*'), '-d', classes, path.join(root, 'tools/TempIntegration.java')], { stdio: 'inherit' });
const child = spawn(java('java'), ['-cp', [classes, path.join(frameworkLib, '*')].join(separator), 'TempIntegration', process.env.TEMP_TEST_PORT || '5182'], { stdio: ['pipe', 'pipe', 'pipe'] });
let readyResolve, readyReject, pending;
const ready = new Promise((resolve,reject) => { readyResolve=resolve; readyReject=reject; });
const lines = readline.createInterface({ input: child.stdout });
let dump;
lines.on('line', line => {
  if (line.startsWith('READY ')) readyResolve(line.slice(6));
  else if (line.startsWith('DUMP ')) dump=JSON.parse(line.slice(5));
  else if (line==='DONE') { pending?.(); pending=undefined; }
});
child.stderr.on('data', data => process.stderr.write(data));
child.on('exit', code => { readyReject(new Error('Harness exited: '+code)); pending?.(); });
async function input(line) { await new Promise(resolve => { pending=resolve; child.stdin.write(line+'\n'); }); }
const checks=[];let browser, meta;
async function check(name,work) { await work(); checks.push({name,passed:true}); console.log('PASS '+name); }
try {
  const timer=setTimeout(()=>readyReject(new Error('Harness startup timed out')),30000);
  try { meta=JSON.parse(await fs.readFile(await ready,'utf8')); } finally { clearTimeout(timer); }
  const api=async (endpoint,method='GET',body,token=meta.admin) => fetch(meta.url+endpoint,{method,body,headers:{...(token?{Authorization:'Bearer '+token}:{}),...(body?{'Content-Type':'application/java-archive'}:{})}});
  const status=async()=>{const r=await api('/api/plugins/temp-channels/status');assert.equal(r.status,200);return r.json();};
  await check('Plugin upload activation and permanent launcher creation work without restart',async()=>{
    const r=await api('/api/web/plugins/upload?filename=temp-channels-1.0.1.jar','POST',await fs.readFile(path.join(root,'build/libs/temp-channels-1.0.1.jar')));
    assert.equal(r.status,201,await r.clone().text());assert.equal((await api('/api/web/plugins/temp-channels/enable','POST')).status,200);
    await expect.poll(async()=>(await status()).launcherId).toBe(20);
  });
  let room;
  await check('Entering launcher creates a temporary room moves its owner and assigns optional channel group',async()=>{
    await input('join 10 20');await expect.poll(async()=>(await status()).channels.length).toBe(1);
    room=(await status()).channels[0].id;await input('dump');assert.ok(dump.moves.includes('10:'+room));assert.equal(dump.queryChannel,'1');
    assert.equal(dump.channels[room].channel_flag_permanent,'0');assert.equal(dump.channels[room].channel_delete_delay,'5');
    assert.ok(dump.groups.includes('5:'+room+':10'));
    assert.match(await fs.readFile(path.join(meta.data,'plugins/temp-channels/channels.properties'),'utf8'),/user-10/);
  });
  await check('An externally moved Query client returns to default and cannot keep a temp room alive',async()=>{
    await input('join 99 '+room);
    await expect.poll(async()=>{await input('dump');return dump.queryChannel;},{timeout:15000}).toBe('1');
  });
  await check('Status requires authentication and read tokens cannot alter settings',async()=>{
    assert.equal((await api('/api/plugins/temp-channels/status','GET',undefined,null)).status,401);
    assert.equal((await api('/api/plugins/temp-channels/status','GET',undefined,meta.read)).status,200);
    assert.equal((await api('/api/plugins/temp-channels/reload','POST',undefined,meta.read)).status,401);
  });
  await check('Actual chat commands enforce room ownership and admin reload permission',async()=>{
    await input('join 11 '+room);await input('chat 11 !temp name Stolen');await input('dump');assert.match(dump.messages.at(-1).msg,/Nur der Ersteller/);
    await input('chat 10 !temp name Mein Raum');await input('chat 10 !temp limit 5');await input('dump');
    assert.equal(dump.channels[room].channel_name,'Mein Raum');assert.equal(dump.channels[room].channel_maxclients,'5');
    await input('chat 10 !temp reload');await input('dump');assert.match(dump.messages.at(-1).msg,/Berechtigung/);
    await input('admin');await input('chat 10 !temp reload');await input('dump');assert.match(dump.messages.at(-1).msg,/Konfiguration geladen/);
  });
  browser=await chromium.launch({headless:true,...(process.env.CERBERUS_BROWSER?{executablePath:process.env.CERBERUS_BROWSER}:{}),args:['--use-angle=swiftshader','--enable-unsafe-swiftshader']});
  const page=await browser.newPage({viewport:{width:1440,height:1100},locale:'de-DE',reducedMotion:'reduce'});
  const errors=[];page.on('pageerror',error=>errors.push(error.message));
  async function nav(name) {
    const toggle=page.getByRole('button',{name:'Navigation öffnen',exact:true});if(await toggle.isVisible())await toggle.click();
    await page.getByRole('navigation',{name:'Hauptnavigation'}).getByRole('link',{name,exact:true}).click();
  }
  const panel=()=>page.locator('[data-plugin-page="temp-channels/control"]');
  await check('Web page shows actual channel and owner status',async()=>{
    await page.goto(meta.url);await page.getByLabel('Zugriffstoken',{exact:true}).fill(meta.admin);await page.getByRole('button',{name:'Mit Token anmelden',exact:true}).click();
    await nav('Temp Channels');await expect(panel().locator('[data-channels]')).toContainText('Mein Raum');
    await expect(panel().locator('[data-channels]')).toContainText('Anne <Admin>');
  });
  for(const width of [1440,768,390,320])await check('Control page fits '+width+'px',async()=>{
    await page.setViewportSize({width,height:1100});assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
    if(width===390)await page.screenshot({path:path.join(root,'build/temp-mobile.png'),fullPage:true});
  });
  await check('Settings persist through web form and polling preserves unsaved edits',async()=>{
    const name=panel().locator('[name="channel-name-template"]');await name.fill('Raum von {name}');
    await page.waitForTimeout(5500);await expect(name).toHaveValue('Raum von {name}');
    await panel().getByRole('button',{name:'Speichern & anwenden',exact:true}).click();
    await expect(panel().locator('[data-message]')).toContainText('Einstellungen übernommen');
    assert.equal((await status()).settings['channel-name-template'],'Raum von {name}');
    assert.match(await fs.readFile(path.join(meta.data,'plugins/temp-channels/config.yml'),'utf8'),/Raum von/);
    const invalid=(await status()).settings;invalid['default-max-clients']=-1;
    const bad=await fetch(meta.url+'/api/plugins/temp-channels/settings',{method:'PUT',headers:{Authorization:'Bearer '+meta.admin,'Content-Type':'application/json'},body:JSON.stringify(invalid)});
    assert.equal(bad.status,400);assert.equal((await status()).settings['default-max-clients'],10);
  });
  await check('Disable and re-enable preserve ownership and owner commands continue working',async()=>{
    assert.equal((await api('/api/web/plugins/temp-channels/disable','POST')).status,200);
    assert.equal((await api('/api/plugins/temp-channels/status')).status,404);
    assert.equal((await api('/api/web/plugins/temp-channels/enable','POST')).status,200);
    await expect.poll(async()=>(await status()).channels.length).toBe(1);
    assert.equal((await status()).settings['channel-name-template'],'Raum von {name}');
    await input('chat 10 !temp name Nach Neustart');await input('dump');assert.equal(dump.channels[room].channel_name,'Nach Neustart');
  });
  await check('Reentering launcher reuses occupied room and empty room deletion is non-forced',async()=>{
    await input('join 10 20');await expect.poll(async()=>{await input('dump');return dump.moves.filter(move=>move.startsWith('10:')).length;}).toBe(2);
    assert.equal(dump.moves.at(-1),'10:'+room);assert.equal((await status()).channels.length,1);
    await input('join 10 1');await input('join 11 1');await expect.poll(async()=>(await status()).channels.length,{timeout:20000}).toBe(0);
    await input('dump');assert.ok(dump.deletes.includes(''+room));assert.equal(dump.channels[20].channel_flag_permanent,'1');assert.ok(dump.channels[1]);
  });
  assert.deepEqual(errors,[]);
  await fs.mkdir(path.join(root,'docs'),{recursive:true});
  await fs.writeFile(path.join(root,'docs/integration-validation.json'),JSON.stringify({mode:'isolated-real-framework',frameworkCommit:'6be3006',checks,browserErrors:errors},null,2)+'\n');
} finally {
  await browser?.close();child.stdin.write('stop\n');
  const stop=setTimeout(()=>child.kill('SIGTERM'),5000);
  if(child.exitCode===null)await new Promise(resolve=>child.once('exit',resolve));clearTimeout(stop);
}
