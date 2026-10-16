'use strict';
const $=id=>document.getElementById(id);
const native=window.AndroidMcp;
let ready=false,last=null,timer;
function config(){return {port:Number($('port').value),lan:$('lan').checked,profile:$('profile').value.trim(),tunnelId:$('tunnelId').value.trim(),accent:$('accent').value,host:$('host').value.trim()||'127.0.0.1'};}
function act(name){
 if(!native){showMessage('Open this interface inside the Android MCP app.');return;}
 const data=config();
 if(name==='startTunnel'){data.key=$('key').value;$('key').value='';}
 native.act(name,JSON.stringify(data));
}
function view(name){
 document.querySelectorAll('.app-view').forEach(el=>el.classList.toggle('active',el.id==='view-'+name));
 document.querySelectorAll('[data-view]').forEach(el=>el.classList.toggle('sidebar-item--active',el.dataset.view===name));
 $('section').textContent=name==='tunnel'?'ChatGPT Tunnel':name[0].toUpperCase()+name.slice(1);
 window.scrollTo(0,0);
}
document.querySelectorAll('[data-view]').forEach(el=>el.addEventListener('click',()=>view(el.dataset.view)));
document.querySelectorAll('[data-view-link]').forEach(el=>el.addEventListener('click',()=>view(el.dataset.viewLink)));
document.querySelectorAll('[data-action]').forEach(el=>el.addEventListener('click',()=>act(el.dataset.action)));
$('shell').addEventListener('change',()=>{if(native)native.act('shell',JSON.stringify({enabled:$('shell').checked}));});
$('privFiles').addEventListener('change',()=>{if(native)native.act('privFiles',JSON.stringify({enabled:$('privFiles').checked}));});
$('fileMode').addEventListener('change',()=>{if(native)native.act('fileMode',JSON.stringify({mode:$('fileMode').value}));});
function applyAccent(hex){const root=document.documentElement;root.style.setProperty('--blue',hex);root.style.setProperty('--blue-dim',hex+'20');const n=parseInt(hex.slice(1),16),v=(((n>>16)&255)*299+((n>>8)&255)*587+(n&255)*114)/1000;root.style.setProperty('--accent-contrast',v>160?'#0a0a0a':'#ffffff');}
$('accent').addEventListener('input',()=>applyAccent($('accent').value));
document.querySelectorAll('[data-color]').forEach(el=>el.addEventListener('click',()=>{$('accent').value=el.dataset.color;applyAccent(el.dataset.color);}));
function showMessage(text){$('toast').textContent=String(text);$('toast').classList.add('visible');clearTimeout(timer);timer=setTimeout(()=>$('toast').classList.remove('visible'),6000);}
function renderState(s){
 last=s;
 if(!ready){$('port').value=s.port;$('lan').checked=s.lan;$('profile').value=s.profile;$('tunnelId').value=s.tunnelId;$('accent').value=s.accent;applyAccent(s.accent);ready=true;}
 $('version').textContent='v'+s.version;
 $('topStatus').textContent=s.running?'Running':'Stopped';$('statusDot').classList.toggle('online',s.running);
 $('serverState').textContent=s.running?'Running':'Stopped';$('serverBadge').textContent=s.running?'LISTENING':'OFFLINE';$('serverBadge').classList.toggle('good',s.running);
 $('tunnelState').textContent=s.tunnel;$('tunnelDetail').textContent=s.tunnel;$('tunnelBadge').textContent=s.tunnel.toUpperCase();$('tunnelBadge').classList.toggle('good',s.tunnel==='Connected');$('tunnelDot').classList.toggle('online',s.tunnel==='Connected');
 $('callCount').textContent=s.calls;$('toolCount').textContent=s.tools;
 $('endpoint').textContent='http://'+(s.lan?'PHONE_LAN_IP':'127.0.0.1')+':'+s.port+'/mcp';
 $('device').textContent=s.device+' · Android '+s.android+' · API '+s.sdk;
 $('shizukuState').textContent=s.shizuku?'Permission granted':s.shizukuRunning?'Running · permission needed':'Start Shizuku first';
 $('rootState').textContent=s.root?'Granted for this session':'Not granted';$('shell').checked=s.shell;
 $('allFilesBadge').textContent=s.allFiles?'GRANTED':'NOT GRANTED';$('allFilesBadge').classList.toggle('good',!!s.allFiles);
 $('privFiles').checked=!!s.privFiles;if(document.activeElement!==$('fileMode'))$('fileMode').value=s.fileMode||'auto';
 $('fileBackendState').textContent=s.privFiles?'Privileged files enabled · Shizuku '+(s.shizuku?'granted':'unavailable')+' · Root '+(s.root?'granted':'not granted'):'Enable this option to use your granted Shizuku or root session with file tools.';
 $('accessBadge').textContent=s.accessibility?'SCREEN ENABLED':'SCREEN OFF';$('accessBadge').classList.toggle('good',!!s.accessibility);
 $('accessSummary').textContent='Accessibility: '+(s.accessibility?'enabled':'permission needed')+' · All files: '+(s.allFiles?'granted':'permission needed');
 $('folderBadge').textContent=s.files?'CONNECTED':'NOT SELECTED';$('folderBadge').classList.toggle('good',s.files);
 $('uptime').textContent=[Math.floor(s.uptime/3600),Math.floor(s.uptime/60)%60,s.uptime%60].map(x=>String(x).padStart(2,'0')).join(':');
 const caps=[['Accessibility',s.accessibility],['Screenshots',s.accessibility&&s.sdk>=30],['Shizuku',s.shizuku],['Root',s.root],['All files',s.allFiles],['Privileged files',s.privFiles],['Shell tool',s.shell],['Notifications',s.notifications]];
 $('caps').replaceChildren(...caps.map(([name,on])=>{const el=document.createElement('div');el.className='cap';const title=document.createElement('strong');title.textContent=name;const value=document.createElement('span');value.textContent=on?'ENABLED':'OFF';value.className=on?'yes':'';el.append(title,value);return el;}));
 const near=$('logs').scrollTop+$('logs').clientHeight >= $('logs').scrollHeight-45;
 $('logs').textContent=s.logs.length?s.logs.map(l=>l.time+'  '+l.message).join('\n'):'Ready.';
 if(near)$('logs').scrollTop=$('logs').scrollHeight;
 $('logDot').classList.toggle('online',s.running);
 if(s.error && window.lastError!==s.error){window.lastError=s.error;showMessage(s.error);}
}
function renderTools(list){
 const rows=list.map(t=>{const row=document.createElement('article');row.className='tool-row';row.dataset.search=(t.name+' '+t.description).toLowerCase();const name=document.createElement('code');name.textContent=t.name;const tag=document.createElement('span');tag.className='tool-tag';tag.textContent=t.annotations.readOnlyHint?'READ':'ACTION';const desc=document.createElement('p');desc.textContent=t.description;row.append(name,tag,desc);return row;});
 $('toolList').replaceChildren(...rows);
 $('toolSearch').addEventListener('input',()=>{const q=$('toolSearch').value.toLowerCase();rows.forEach(row=>row.hidden=!row.dataset.search.includes(q));});
}
if(native){try{renderState(JSON.parse(native.state()));renderTools(JSON.parse(native.tools()));}catch(e){showMessage(e.message);}}
window.renderState=renderState;window.showMessage=showMessage;
