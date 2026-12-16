import {useEffect,useState} from 'react';
import {workflowApi} from '../workflow/api';
import {workflowError} from '../shared/errors';
import type {VendorView} from '../workflow/types';
export function ProductionVendors({value,disabled,onChange}:{value:unknown;disabled:boolean;onChange:(value:string)=>void}){
 const [vendors,setVendors]=useState<VendorView[]|null>(null),[error,setError]=useState(''),[attempt,setAttempt]=useState(0);
 useEffect(()=>{let active=true;workflowApi.vendors().then(rows=>{if(active){setVendors(rows);setError('');}},e=>{if(active)setError(workflowError(e));});return()=>{active=false;};},[attempt]);
 const selected=String(value??'').split(',').filter(Boolean);
 return <fieldset disabled={disabled}><legend>Production vendors</legend>{error?<p role="alert">{error} <button type="button" className="ck-btn ck-btn-ghost" onClick={()=>setAttempt(n=>n+1)}>Retry vendors</button></p>:vendors===null?<p role="status">Loading vendors...</p>:<>{vendors.filter(vendor=>vendor.active||selected.includes(String(vendor.id))).map(vendor=><label className="ck-production-check" key={vendor.id}><input type="checkbox" checked={selected.includes(String(vendor.id))} onChange={event=>onChange((event.target.checked?[...selected,String(vendor.id)]:selected.filter(id=>id!==String(vendor.id))).join(','))}/>{vendor.name}{vendor.city?` · ${vendor.city}`:''}{vendor.active?'':' (inactive)'}</label>)}{!vendors.length&&<p>No vendors configured. Operator Superadmin can add vendors in Workflow set-up.</p>}</>}</fieldset>;
}
