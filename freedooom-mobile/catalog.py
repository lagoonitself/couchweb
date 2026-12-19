import concurrent.futures,json,subprocess,pathlib
groups = """Telugu 8178634 2631186 4849438 9389998 12735488 8948790 20850406
Hindi 5074352 1187043 2338151 2082197 6452574 8108198 12844910 15354916 1562872 3863552
Tamil 9179430 15097216 9263550 10189514 7019842 0376127
Malayalam 26458038 3417422 2218988
Kannada 7838252 10698680 15327088 7466810
English 1375666 0816692 1160419 15239678 0133093 0468569 1745960 9362722 0111161
Korean 6751668 0364569 5700672 4016934 1216496
Japanese 0245429 5311514 0119698 0347149 23289160
Spanish 0457430 4857264 3011894 1305806
French 0211915 1675434 8613070 0401383
Bengali 0048473 0052572
Marathi 5312232
"""
def search(name):
 import urllib.parse
 url='https://v3-cinemeta.strem.io/catalog/movie/top/search='+urllib.parse.quote(name)+'.json'
 return json.loads(subprocess.check_output(['curl','-fsSL','--max-time','10',url]))['metas'][0]['id'][2:]
for lang,names in [('Punjabi',['Jatt & Juliet','Carry on Jatta','Angrej']),('Marathi',['Natsamrat','Katyar Kaljat Ghusali']),('Malayalam',['Premam','Aavesham']),('Bengali',['Charulata'])]:
 for name in names:
  try: groups+='\n'+lang+' '+search(name)
  except Exception: pass
def fetch(pair):
 lang,id=pair
 try:
  m=json.loads(subprocess.check_output(['curl','-fsSL','--max-time','16','https://v3-cinemeta.strem.io/meta/movie/tt'+id+'.json']))['meta']
  print(lang,id,m['name'],flush=True)
  m['lang']=lang
  for k in ['poster']+(['background'] if id=='8178634' else []):
   path='art/'+id+k+'.jpg'
   data=subprocess.check_output(['curl','-fsSL','--max-time','18',m[k]])
   subprocess.run(['magick','-','-thumbnail','1600x900' if k=='background' else '280x420','-quality','84','assets/'+path],input=data,check=True)
   m[k]=path
  return {k:m.get(k) for k in 'lang name id imdb_id moviedb_id genre releaseInfo released runtime imdbRating description poster background'.split()}
 except Exception as e:print(e)
with concurrent.futures.ThreadPoolExecutor(8) as pool:
 movies=list(filter(None,pool.map(fetch,[(line.split()[0],i) for line in groups.splitlines() if line.strip() for i in line.split()[1:]])))
pathlib.Path('assets/catalog.json').write_text(json.dumps(movies))
