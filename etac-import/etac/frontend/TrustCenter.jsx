import React, {useEffect,useState} from 'react';
import './trust-center.css';
// Supply the host application's authenticated fetch wrapper (including CSRF handling).
export default function TrustCenter({apiFetch, projectId}) {
 const [events,setEvents]=useState([]),[error,setError]=useState(''),[loading,setLoading]=useState(true);
 useEffect(()=>{let active=true; setLoading(true);setError('');setEvents([]);
 if(!projectId){setLoading(false);return;}
 Promise.resolve().then(()=>apiFetch(`/api/etac/projects/${encodeURIComponent(projectId)}/audit`)).then(r=>{if(!r.ok)throw Error(`Request failed (${r.status})`);return r.json()}).then(data=>{if(active)setEvents(data)}).catch(e=>{if(active)setError(e.message)}).finally(()=>{if(active)setLoading(false)});return()=>{active=false};},[apiFetch,projectId]);
 return <section className="etac"><h1>Enterprise Trust & Accountability Center</h1><p>Project activity and security audit</p>{!projectId?<p>Select a project.</p>:loading?<p>Loading…</p>:error?<p role="alert">{error}</p>:<><div className="etac-card"><small>Recent audit events</small><h2>{events.length}</h2></div><table><thead><tr><th>Time</th><th>Employee ID</th><th>Event</th><th>Reference</th></tr></thead><tbody>{events.map(e=><tr key={e.id}><td>{new Date(e.occurredAt).toLocaleString()}</td><td>{e.actorId}</td><td>{e.eventType}</td><td>{e.objectRef}</td></tr>)}</tbody></table>{!events.length&&<p>No events recorded.</p>}</>}</section>;
}
