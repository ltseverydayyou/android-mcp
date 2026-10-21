'use strict';
const $=id=>document.getElementById(id);
const native=window.AndroidMcp;
let ready=false,last=null,timer,keyBusy=false;

function config(){return {port:Number($('port').value),lan:$('lan').checked,profile:$('profile').value.trim(),tunnelId:$('tunnelId').value.trim(),accent:$('accent').value,host:$('host').value.trim()||'127.0.0.1'};}
function act(name){
 if(!native){showMessage('Open this interface inside the Android MCP app.');return;}
 if(name==='startTunnel'&&keyBusy)return;
 const data=config();
 if(name==='startTunnel'){
  if(!data.tunnelId){showMessage('Paste your tunnel ID first.');$('tunnelId').focus();return;}
  if(!$('key').value.trim()&&!(last&&last.hasRuntimeKey)){showMessage('Paste a runtime API key first.');$('key').focus();return;}
  data.key=$('key').value;
  keyBusy=true;
  updateKey();
 }
 native.act(name,JSON.stringify(data));
}
function view(name){
 document.querySelectorAll('.app-view').forEach(el=>el.classList.toggle('active',el.id==='view-'+name));
 document.querySelectorAll('[data-view]').forEach(el=>{
  const active=el.dataset.view===name;
  el.classList.toggle('sidebar-item--active',active);
  el.setAttribute('aria-pressed',String(active));
 });
 $('section').textContent=name==='tunnel'?'ChatGPT Tunnel':name[0].toUpperCase()+name.slice(1);
 window.scrollTo(0,0);
}
document.querySelectorAll('[data-view]').forEach(el=>el.addEventListener('click',()=>view(el.dataset.view)));
document.querySelectorAll('[data-view-link]').forEach(el=>el.addEventListener('click',()=>view(el.dataset.viewLink)));
document.querySelectorAll('[data-action]').forEach(el=>el.addEventListener('click',()=>act(el.dataset.action)));
$('shell').addEventListener('change',()=>{if(native)native.act('shell',JSON.stringify({enabled:$('shell').checked}));});
$('privFiles').addEventListener('change',()=>{if(native)native.act('privFiles',JSON.stringify({enabled:$('privFiles').checked}));});
$('fileMode').addEventListener('change',()=>{if(native)native.act('fileMode',JSON.stringify({mode:$('fileMode').value}));});
$('saveKey').addEventListener('change',()=>{
 if(!native){$('saveKey').checked=false;showMessage('Open this interface inside the Android MCP app.');return;}
 keyBusy=true;
 updateKey();
 native.act('saveRuntimeKey',JSON.stringify({enabled:$('saveKey').checked,key:$('key').value}));
});
$('showKey').addEventListener('click',()=>{
 const show=$('key').type==='password';
 $('key').type=show?'text':'password';
 $('showKey').textContent=show?'Hide':'Show';
 $('showKey').setAttribute('aria-pressed',String(show));
});
function updateKey(){
 $('saveKey').disabled=keyBusy;
 $('key').disabled=keyBusy;
 $('showKey').disabled=keyBusy;
 document.querySelector('[data-action="startTunnel"]').disabled=keyBusy;
 const saved=!!(last&&last.hasRuntimeKey);
 $('key').placeholder=saved?'Saved on this phone · paste to replace':'Paste runtime API key';
 $('keyState').textContent=keyBusy?'Please wait…':saved?'Saved on this phone':last&&last.saveRuntimeKey?'Will save when you connect':'Not saved';
 $('keyState').classList.toggle('good',saved);
 $('keyNote').textContent=last&&last.saveRuntimeKey
  ?'Your key is encrypted on this phone so you can reconnect after closing the app. Switch this off to delete the saved copy.'
  :'Your key is used for this connection only. Paste it again after stopping the tunnel or restarting the app.';
}
function keyActionDone(accepted){
 keyBusy=false;
 if(accepted){$('key').value='';$('key').type='password';$('showKey').textContent='Show';$('showKey').setAttribute('aria-pressed','false');}
 if(native)renderState(JSON.parse(native.state()));
 else updateKey();
}
function applyAccent(hex){
 const root=document.documentElement,n=parseInt(hex.slice(1),16);
 root.style.setProperty('--blue',hex);
 root.style.setProperty('--blue-dim',hex+'20');
 const rgb=[(n>>16)&255,(n>>8)&255,n&255].map(v=>{v/=255;return v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4);});
 root.style.setProperty('--accent-contrast',rgb[0]*.2126+rgb[1]*.7152+rgb[2]*.0722>.179?'#0a0a0a':'#ffffff');
 document.querySelectorAll('[data-color]').forEach(el=>el.setAttribute('aria-pressed',String(el.dataset.color===hex)));
}
$('accent').addEventListener('input',()=>applyAccent($('accent').value));
document.querySelectorAll('[data-color]').forEach(el=>el.addEventListener('click',()=>{$('accent').value=el.dataset.color;applyAccent(el.dataset.color);}));
function showMessage(text){$('toast').textContent=String(text);$('toast').classList.add('visible');clearTimeout(timer);timer=setTimeout(()=>$('toast').classList.remove('visible'),6000);}
function renderState(s){
 last=s;
 if(!ready){$('port').value=s.port;$('lan').checked=s.lan;$('profile').value=s.profile;$('tunnelId').value=s.tunnelId;$('accent').value=s.accent;applyAccent(s.accent);ready=true;}
 if(!keyBusy)$('saveKey').checked=!!s.saveRuntimeKey;
 updateKey();
 $('version').textContent='v'+s.version;
 $('topStatus').textContent=s.running?'Running':'Stopped';$('statusDot').classList.toggle('online',s.running);
 $('serverState').textContent=s.running?'Running':'Stopped';$('serverBadge').textContent=s.running?'RUNNING':'STOPPED';$('serverBadge').classList.toggle('good',s.running);
 document.querySelectorAll('[data-action="start"]').forEach(el=>el.disabled=!!s.running);
 document.querySelectorAll('[data-action="stop"]').forEach(el=>el.disabled=!s.running);
 document.querySelectorAll('[data-action="stopTunnel"]').forEach(el=>el.disabled=!s.running||s.tunnel==='Stopped');
 document.querySelector('[data-action="startTunnel"]').textContent=keyBusy?'Please wait…':s.tunnel==='Connected'?'Reconnect tunnel':'Start server & tunnel';
 $('tunnelState').textContent=s.tunnel;$('tunnelDetail').textContent=s.tunnel;$('tunnelBadge').textContent=s.tunnel.toUpperCase();$('tunnelBadge').classList.toggle('good',s.tunnel==='Connected');$('tunnelDot').classList.toggle('online',s.tunnel==='Connected');
 $('callCount').textContent=s.calls;$('toolCount').textContent=s.tools;
 $('endpoint').textContent='http://'+(s.lan?'PHONE_LAN_IP':'127.0.0.1')+':'+s.port+'/mcp';
 $('device').textContent=s.device+' · Android '+s.android;
 $('shizukuState').textContent=s.shizuku?'Permission granted':s.shizukuRunning?'Running · permission needed':'Start Shizuku first';
 $('rootState').textContent=s.root?'Granted for this session':'Not granted';$('shell').checked=s.shell;
 $('allFilesBadge').textContent=s.allFiles?'GRANTED':'NOT GRANTED';$('allFilesBadge').classList.toggle('good',!!s.allFiles);
 $('privFiles').checked=!!s.privFiles;if(document.activeElement!==$('fileMode'))$('fileMode').value=s.fileMode||'auto';
 $('fileBackendState').textContent=s.privFiles?'Privileged files enabled · Shizuku '+(s.shizuku?'granted':'unavailable')+' · Root '+(s.root?'granted':'not granted'):'Enable this option to use your granted Shizuku or root session with file tools.';
 $('accessBadge').textContent=s.accessibility?'SCREEN ENABLED':'SCREEN OFF';$('accessBadge').classList.toggle('good',!!s.accessibility);
 $('accessSummary').textContent='Screen controls '+(s.accessibility?'enabled':'need Accessibility')+' · File access '+(s.allFiles?'granted':'needs permission');
 $('folderBadge').textContent=s.files?'CONNECTED':'NOT SELECTED';$('folderBadge').classList.toggle('good',s.files);
 $('uptime').textContent=[Math.floor(s.uptime/3600),Math.floor(s.uptime/60)%60,s.uptime%60].map(x=>String(x).padStart(2,'0')).join(':');
 const caps=[['Screen controls',s.accessibility],['Screenshots',s.accessibility&&s.sdk>=30],['Shizuku',s.shizuku],['Root',s.root],['All files',s.allFiles],['Privileged files',s.privFiles],['Shell commands',s.shell],['Notifications',s.notifications]];
 $('caps').replaceChildren(...caps.map(([name,on])=>{const el=document.createElement('div');el.className='cap';const title=document.createElement('strong');title.textContent=name;const value=document.createElement('span');value.textContent=on?'Enabled':'Off';value.className=on?'yes':'';el.append(title,value);return el;}));
 const near=$('logs').scrollTop+$('logs').clientHeight >= $('logs').scrollHeight-45;
 const logs=s.logs.length?s.logs.map(l=>l.time+'  '+l.message).join('\n'):'No activity yet.';
 if($('logs').textContent!==logs){$('logs').textContent=logs;if(near)$('logs').scrollTop=$('logs').scrollHeight;}
 $('logDot').classList.toggle('online',s.running);
 if(s.error&&window.lastError!==s.error){window.lastError=s.error;showMessage(s.error);}
}
function renderTools(list){
 const rows=list.map(t=>{const row=document.createElement('article');row.className='tool-row';row.dataset.search=(t.name+' '+t.description).toLowerCase();const name=document.createElement('code');name.textContent=t.name;const tag=document.createElement('span');tag.className='tool-tag';tag.textContent=t.annotations.readOnlyHint?'READ':'ACTION';const desc=document.createElement('p');desc.textContent=t.description;row.append(name,tag,desc);return row;});
 $('toolList').replaceChildren(...rows);
 function search(){const q=$('toolSearch').value.toLowerCase().trim();let count=0;rows.forEach(row=>{row.hidden=!row.dataset.search.includes(q);if(!row.hidden)count++;});$('toolResult').textContent=count?count+' '+(count===1?'tool':'tools'):'No matching tools. Try another search.';}
 $('toolSearch').addEventListener('input',search);
 search();
}
if(native){try{renderState(JSON.parse(native.state()));renderTools(JSON.parse(native.tools()));}catch(e){showMessage(e.message);}}
window.renderState=renderState;window.showMessage=showMessage;window.keyActionDone=keyActionDone;
