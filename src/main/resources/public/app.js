const $ = s => document.querySelector(s);
const safe = x => String(x ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const state = { user:null, page:'overview', rooms:[], bookings:[], tasks:[], users:[], staff:[], messages:[], assistantHistory:[], assistantOpen:false, assistantLoading:false };
const allowed = {
  ADMIN:['overview','rooms','bookings','tasks','users','audit','messages'],
  RECEPTION:['overview','rooms','bookings','tasks','messages'],
  HOUSEKEEPING:['overview','rooms','tasks','messages'],
  INSPECTOR:['overview','rooms','tasks','messages'],
  TECHNICIAN:['overview','rooms','tasks','messages'],
  MANAGER:['overview','rooms','bookings','tasks','audit','messages']
};
const labels = {overview:'Overview',rooms:'Rooms',bookings:'Reservations',tasks:'Work orders',users:'Staff accounts',audit:'Activity log',messages:'Messages'};
async function api(path, data) {
  const res = await fetch('/api/'+path,{method:data===undefined?'GET':'POST',headers:{'Content-Type':'application/json'},credentials:'same-origin',body:data===undefined?undefined:JSON.stringify(data)});
  const json = await res.json(); if(!res.ok)throw new Error(json.error || 'Request failed');return json;
}
function notice(text,bad=false){const n=$('#notice');n.textContent=text;n.className=bad?'bad':'';}
function pill(text){return `<span class="pill ${safe(String(text).toLowerCase())}">${safe(text)}</span>`;}
function panel(title,inner,hint=''){return `<section class="panel"><h2>${safe(title)}</h2>${hint?`<p class="hint">${safe(hint)}</p>`:''}${inner}</section>`;}
function table(headers,rows){return `<div class="table-wrap"><table><thead><tr>${headers.map(h=>`<th>${safe(h)}</th>`).join('')}</tr></thead><tbody>${rows.length?rows.map(r=>`<tr>${r.map(v=>`<td>${v}</td>`).join('')}</tr>`).join(''):`<tr><td colspan="${headers.length}" class="empty">No records yet</td></tr>`}</tbody></table></div>`;}
function selectRooms(filter=()=>true){return state.rooms.filter(filter).map(r=>`<option value="${r.id}">${safe(r.room_number)} · ${safe(r.status)}</option>`).join('');}
function submitForm(id,endpoint,convert=d=>d){setTimeout(()=>{const form=document.getElementById(id);if(!form)return;form.addEventListener('submit',async e=>{e.preventDefault();const data=Object.fromEntries(new FormData(form));try{await api(endpoint,convert(data));notice('Saved successfully');await load();}catch(err){notice(err.message,true);}});},0);}
function actionsForBooking(b){if(!['ADMIN','RECEPTION'].includes(state.user.role))return '—';let html='';if(b.status==='RESERVED')html+=`<button class="secondary" data-book="${b.id}" data-action="checkin">Check in</button><button class="secondary" data-book="${b.id}" data-action="cancel">Cancel</button>`;if(b.status==='CHECKED_IN')html+=`<button class="primary" data-book="${b.id}" data-action="checkout">Check out</button>`;return html||'—';}
function overview(){const counts={};state.rooms.forEach(r=>counts[r.status]=(counts[r.status]||0)+1);return `<div class="grid">${[['Total rooms',state.rooms.length],['Available',counts.AVAILABLE||0],['Occupied',counts.OCCUPIED||0],['Cleaning',counts.CLEANING||0],['Inspection',counts.INSPECTION||0],['Maintenance',counts.MAINTENANCE||0]].map(([label,num])=>`<div class="stat"><span>${label}</span><strong>${num}</strong></div>`).join('')}</div>`+panel('Today’s workflow',`<p>Bookings are managed by reception. Housekeeping completes cleaning, then an inspector approves the room before it becomes available again.</p><p><b>${state.tasks.filter(t=>t.status!=='DONE').length}</b> open work orders need attention.</p>`);
}
function rooms(){const add=state.user.role==='ADMIN'?panel('Add a room — administrator only',`<form id="addRoom" class="form-grid"><label>Room number<input name="number" placeholder="301" required></label><label>Room type<input name="type" placeholder="Standard" required></label><label>Nightly rate (RWF)<input name="rate" type="number" min="0" step="0.01" required></label><button class="primary">Add room</button></form>`):'';
  return add+panel('Room inventory',table(['Room','Type','Rate (RWF)','Status'],state.rooms.map(r=>[safe(r.room_number),safe(r.room_type),Number(r.nightly_rate).toLocaleString(),pill(r.status)])),'A room is ready only when its status is AVAILABLE.');}
function bookings(){const add=['ADMIN','RECEPTION'].includes(state.user.role)?panel('Create reservation — reception',`<form id="reserve" class="form-grid"><label>Room<select name="roomId" required>${selectRooms(r=>['AVAILABLE','RESERVED'].includes(r.status))}</select></label><label>Guest name<input name="guest" required></label><label>Guest phone<input name="phone"></label><label>Check-in<input name="from" type="date" required></label><label>Check-out<input name="to" type="date" required></label><button class="primary">Reserve room</button></form>`,'Reservations for the same room cannot have overlapping dates.'):'';
  return add+panel('Reservation records',table(['ID','Room','Guest','From','To','Status','Actions'],state.bookings.map(b=>[b.id,safe(b.room_number),safe(b.guest_name),safe(b.check_in),safe(b.check_out),pill(b.status),actionsForBooking(b)])));
}
function taskActions(t){if(t.status==='DONE')return 'Completed';let html='';const role=state.user.role;const match={CLEANING:'HOUSEKEEPING',INSPECTION:'INSPECTOR',MAINTENANCE:'TECHNICIAN'}[t.task_type];if(role===match||role==='ADMIN'){
 html+=`<button class="primary" data-task="${t.id}" data-action="complete">${t.task_type==='INSPECTION'?'Pass inspection':'Complete task'}</button>`;
 if(t.task_type==='INSPECTION')html+=`<button class="secondary" data-task="${t.id}" data-action="fail">Fail inspection</button>`;
}if(['ADMIN','MANAGER'].includes(role))html+=`<button class="secondary" data-task="${t.id}" data-action="assign">Assign</button>`;
return html||'View only';}
function tasks(){const report=['ADMIN','MANAGER','RECEPTION','HOUSEKEEPING','INSPECTOR'].includes(state.user.role)?panel('Report maintenance issue',`<form id="maintenance" class="form-grid"><label>Room<select name="roomId" required>${selectRooms(r=>!['OCCUPIED','MAINTENANCE'].includes(r.status))}</select></label><label>Issue description<input name="description" placeholder="Air conditioner not working" required></label><button class="primary">Create maintenance ticket</button></form>`):'';
return report+panel('Housekeeping, inspections & repairs',table(['ID','Room','Type','Description','Assigned','Status','Actions'],state.tasks.map(t=>[t.id,safe(t.room_number),pill(t.task_type),safe(t.description),safe(t.assigned_name||'Unassigned'),pill(t.status),taskActions(t)])),'Cleaning completion sends a room to inspection. Only an inspector can approve readiness.');}
function users(){return panel('Create staff account — administrator only',`<form id="addUser" class="form-grid"><label>Username<input name="username" required></label><label>Full name<input name="name" required></label><label>Role<select name="role">${['ADMIN','RECEPTION','HOUSEKEEPING','INSPECTOR','TECHNICIAN','MANAGER'].map(r=>`<option>${r}</option>`).join('')}</select></label><label>Temporary password<input name="password" type="password" minlength="10" required></label><button class="primary">Create account</button></form>`)+panel('Staff directory',table(['ID','Username','Name','Role','Active'],state.users.map(u=>[u.id,safe(u.username),safe(u.display_name),pill(u.role),u.active?'Yes':'No'])));}
function messagesPage(){
 const recipients=state.staff.filter(u=>u.id!==state.user.id);
 const options=`<option value="all">All active staff</option>`+recipients.map(u=>`<option value="${u.id}">${safe(u.display_name)} (${safe(u.role)})</option>`).join('');
 const compose=panel('New private message',`<form id="sendMessage" class="form-grid"><label>To<select name="recipientId" required>${options}</select></label><label>Message<textarea name="message" maxlength="1000" rows="3" required placeholder="Write to a colleague..."></textarea></label><button class="primary" type="submit">Send message</button></form>`);
 const history=panel('Recent messages',table(['Time','From','To','Message'],state.messages.map(m=>[safe(m.created_at),safe(m.sender_name),safe(m.recipient_name),safe(m.message_text)])),'Only messages you sent or received are shown.');
 return compose+history+`<button class="secondary" id="refreshMessages" type="button">Refresh messages</button>`;
}
function renderAssistantConversation(){
 const conversation=$('#assistantConversation');
 conversation.replaceChildren();
 if(!state.assistantHistory.length){
  const greeting=document.createElement('p');greeting.className='assistant-greeting';greeting.textContent='Hello! How can I help you with rooms, reservations or work orders?';conversation.append(greeting);
 }
 state.assistantHistory.forEach(message=>{
  const bubble=document.createElement('p');bubble.className=`assistant-message ${message.who==='You'?'user':'bot'}`;bubble.textContent=message.text;conversation.append(bubble);
 });
 if(state.assistantLoading){const loading=document.createElement('p');loading.className='assistant-message bot assistant-loading';loading.textContent='Haven is thinking...';conversation.append(loading);}
 conversation.scrollTop=conversation.scrollHeight;
 $('#assistantPanel').hidden=!state.assistantOpen;
 $('#assistantLauncher').setAttribute('aria-expanded',String(state.assistantOpen));
 $('#assistantLauncher').setAttribute('aria-label',state.assistantOpen?'Close Haven Assistant':'Open Haven Assistant');
 $('#assistantSend').disabled=state.assistantLoading;
 document.querySelectorAll('[data-assistant-question]').forEach(button=>{button.disabled=state.assistantLoading;});
}
async function askAssistant(question){
 state.assistantHistory.push({who:'You',text:question});
 state.assistantLoading=true;renderAssistantConversation();
 try{
  const result=await api('assistant',{question});
  state.assistantHistory.push({who:'Haven Assistant',text:result.answer});
 }catch(error){
  state.assistantHistory.push({who:'Haven Assistant',text:`I couldn't reach the assistant. ${error.message}`});
 }finally{
  state.assistantLoading=false;renderAssistantConversation();
 }
}
async function render(){const role=state.user.role;$('#pageTitle').textContent=labels[state.page];$('#roleTag').textContent=role;$('#profile').innerHTML=`<b>${safe(state.user.name)}</b><br><small>${safe(role)}</small>`;$('#navigation').innerHTML=allowed[role].map(p=>`<button data-page="${p}" class="${p===state.page?'active':''}">${labels[p]}</button>`).join('');
 const content=$('#content');content.innerHTML=state.page==='overview'?overview():state.page==='rooms'?rooms():state.page==='bookings'?bookings():state.page==='tasks'?tasks():state.page==='users'?users():state.page==='messages'?messagesPage():panel('Recent actions',table(['Action','Details','Time'],state.audit.map(a=>[safe(a.action),safe(a.details),safe(a.created_at)])));
 if(state.page==='rooms'&&role==='ADMIN')submitForm('addRoom','rooms',d=>({...d,rate:Number(d.rate)}));
 if(state.page==='bookings'&&['ADMIN','RECEPTION'].includes(role))submitForm('reserve','bookings',d=>({...d,roomId:Number(d.roomId)}));
 if(state.page==='tasks'&&['ADMIN','MANAGER','RECEPTION','HOUSEKEEPING','INSPECTOR'].includes(role))submitForm('maintenance','maintenance',d=>({...d,roomId:Number(d.roomId)}));
 if(state.page==='users')submitForm('addUser','users');
 if(state.page==='messages'){
   const form=document.getElementById('sendMessage');
   form?.addEventListener('submit',async e=>{e.preventDefault();try{const d=Object.fromEntries(new FormData(form));const result=await api('messages',{recipientId:d.recipientId==='all'?'all':Number(d.recipientId),message:d.message});notice(d.recipientId==='all'?`Message sent to ${result.recipientCount} active staff members`:'Message sent');await load();}catch(err){notice(err.message,true);}});
   document.getElementById('refreshMessages')?.addEventListener('click',()=>load().catch(e=>notice(e.message,true)));
 }
 renderAssistantConversation();
}
async function load(){const role=state.user.role;const [rooms,bookings,tasks]=await Promise.all([api('rooms'),api('bookings'),api('tasks')]);state.rooms=rooms;state.bookings=bookings;state.tasks=tasks;
 if(['ADMIN','MANAGER'].includes(role))state.users=await api('users');
 if(state.page==='messages'){const [staff,messages]=await Promise.all([api('staff'),api('messages')]);state.staff=staff;state.messages=messages;}
 if(state.page==='audit')state.audit=await api('audit');await render();}
async function signIn(){try{const me=await api('me');if(me.authenticated===false)return;state.user=me;$('#login').hidden=true;$('#app').hidden=false;await load();}catch(err){$('#loginError').textContent=err.message;}}
$('#loginForm').addEventListener('submit',async e=>{e.preventDefault();const d=Object.fromEntries(new FormData(e.target));try{state.user=await api('login',d);$('#login').hidden=true;$('#app').hidden=false;$('#loginError').textContent='';await load();}catch(err){$('#loginError').textContent=err.message;}});
$('#logout').addEventListener('click',async()=>{state.assistantHistory=[];state.assistantOpen=false;state.assistantLoading=false;await api('logout',{});location.reload();});
$('#assistantLauncher').addEventListener('click',()=>{state.assistantOpen=!state.assistantOpen;renderAssistantConversation();if(state.assistantOpen)$('#assistantQuestion').focus();});
$('#assistantClose').addEventListener('click',()=>{state.assistantOpen=false;renderAssistantConversation();$('#assistantLauncher').focus();});
$('#assistantForm').addEventListener('submit',async event=>{
 event.preventDefault();
 const input=$('#assistantQuestion');const question=input.value.trim();
 if(!question||state.assistantLoading)return;
 input.value='';await askAssistant(question);input.focus();
});
$('#assistantQuestion').addEventListener('keydown',event=>{
 if(event.key==='Enter'&&!event.shiftKey){event.preventDefault();$('#assistantForm').requestSubmit();}
});
$('#assistantQuickStats').addEventListener('click',async event=>{
 const button=event.target.closest('[data-assistant-question]');
 if(!button||state.assistantLoading)return;
 await askAssistant(button.dataset.assistantQuestion);
});
document.addEventListener('click',async e=>{
 const nav=e.target.closest('[data-page]');if(nav){state.page=nav.dataset.page;notice('');try{await load();}catch(err){notice(err.message,true);}return;}
 const book=e.target.closest('[data-book]');const task=e.target.closest('[data-task]');
 try{
  if(book){await api('booking-action',{bookingId:Number(book.dataset.book),action:book.dataset.action});notice('Booking updated');await load();}
  if(task){const id=Number(task.dataset.task);const action=task.dataset.action;
   if(action==='complete')await api('task-complete',{taskId:id});
   if(action==='fail'){const note=prompt('Why did this inspection fail?');if(note===null)return;await api('inspection-fail',{taskId:id,note});}
   if(action==='assign'){const candidates=state.users.filter(u=>u.active&&u.role===({CLEANING:'HOUSEKEEPING',INSPECTION:'INSPECTOR',MAINTENANCE:'TECHNICIAN'}[state.tasks.find(t=>t.id===id).task_type]));const choice=prompt('Enter staff ID: '+candidates.map(u=>`${u.id}=${u.display_name}`).join(', '));if(choice===null)return;await api('task-assign',{taskId:id,staffId:Number(choice)});}
   notice('Work order updated');await load();
  }
 }catch(err){notice(err.message,true);}
});
signIn();
