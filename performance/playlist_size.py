"""Local-only Xtream inventory. Run with pythonw on the test PC."""
import json
import queue
import threading
from pathlib import Path
from urllib.parse import urlsplit
from datetime import datetime
import tkinter as tk
from tkinter import ttk
import requests
from defusedxml import ElementTree as ET

class Limited:
    def __init__(self,response,limit):
        self.response=response
        self.left=limit
    def read(self,n=-1):
        data=self.response.raw.read(min(self.left+1,n if n>0 else self.left+1),decode_content=True)
        self.left-=len(data)
        if self.left<0: raise ValueError()
        return data

def inventory(host,user,password,guide):
    u=urlsplit(host.strip())
    if (u.scheme!='https' or not u.hostname or u.username is not None or u.password is not None
        or u.query or u.fragment or u.path not in ('','/') or '\\' in host):
        raise ValueError()
    base='https://'+u.netloc
    auth=dict(username=user,password=password)
    with requests.Session() as session:
        session.trust_env=False
        def read(path,params):
            r=session.get(base+'/'+path,params=params,timeout=(8,30),allow_redirects=False,stream=True)
            if r.status_code!=200:
                r.close()
                raise ValueError()
            return r
        with read('player_api.php',dict(auth,action='get_live_streams')) as response:
            rows=json.loads(Limited(response,64*1024**2).read())
            if not isinstance(rows,list) or not rows: raise ValueError()
            result=dict(channels=len(rows),groups=len({str(x.get('category_id')) for x in rows}))
            del rows
        if guide:
            with read('xmltv.php',auth) as response:
                count=0
                dates=set()
                for _,node in ET.iterparse(Limited(response,256*1024**2),events=('end',),forbid_dtd=False):
                    if node.tag=='programme':
                        count+=1
                        dates.add(datetime.strptime(node.attrib['start'][:8],'%Y%m%d').date())
                    node.clear()
                if not count: raise ValueError()
                result.update(programmes=count,guide_days=len(dates))
        return result

def main():
    root=tk.Tk()
    root.title('Nuvio  |  Local playlist sizing')
    pane=ttk.Frame(root,padding=22)
    pane.grid()
    ttk.Label(pane,text='Measure your Xtream library',font=('Segoe UI',15,'bold')).grid(row=0,columnspan=2,sticky='w')
    ttk.Label(pane,text='Only your provider receives login details. HTTPS required.\nOnly counts are saved. No streams are played.').grid(row=1,columnspan=2,pady=10,sticky='w')
    fields=[]
    for i,title in enumerate(['Server (https://host:port)','Username','Password'],2):
        ttk.Label(pane,text=title).grid(row=i,column=0,sticky='w',pady=5)
        entry=ttk.Entry(pane,width=38,show='*' if i>2 else '')
        entry.grid(row=i,column=1)
        fields.append(entry)
    guide=tk.BooleanVar(value=False)
    ttk.Checkbutton(pane,variable=guide,text='Also count guide listings (larger download)').grid(row=5,columnspan=2,pady=10)
    status=ttk.Label(pane,text='Ready',wraplength=410)
    status.grid(row=7,columnspan=2,pady=10)
    messages=queue.Queue()
    def worker(values,want):
        try:
            stats=inventory(*values,want)
            path=Path(__file__).with_name('playlist-counts.json')
            path.write_text(json.dumps(stats,indent=2),encoding='utf8')
            messages.put('Saved playlist-counts.json   '+str(stats))
        except Exception:
            messages.put('Unable to read this provider. Check the HTTPS server and login, or disable guide counting. No new counts saved.')
    def poll():
        if messages.empty(): root.after(300,poll); return
        status.configure(text=messages.get())
        button.configure(state='normal')
    def start():
        values=[e.get() for e in fields]
        if not all(values): status.configure(text='Complete all three fields.');return
        for e in fields[1:]: e.delete(0,'end')
        button.configure(state='disabled')
        status.configure(text='Reading provider metadata…')
        threading.Thread(target=worker,args=(values,guide.get()),daemon=True).start()
        root.after(300,poll)
    button=ttk.Button(pane,text='Count library',command=start)
    button.grid(row=6,columnspan=2)
    root.mainloop()

if __name__=='__main__': main()
