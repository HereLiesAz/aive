import json,sys,numpy as np,onnxruntime as ort
from tokenizers import Tokenizer
root=sys.argv[1]
tok=Tokenizer.from_file(root+"/tokenizer.json").compile()
s=ort.InferenceSession(root+"/model.onnx",providers=["CPUExecutionProvider"])
texts=["The build failed because the gradle cache was stale.","A stale gradle cache broke the build.","Tea and weather are unrelated words.","Ünïcödé café, naïve résumé — 日本語のテキスト and emoji 🙂.","",
 "Short.", " ".join(["The memory layer banks every chat turn and links related paragraphs by meaning."]*30)]
texts=[t for t in texts if t]
enc=[tok.encode(t) for t in texts]
L=max(len(e.ids) for e in enc)
ids=np.zeros((len(enc),L),np.int64);m=np.zeros_like(ids)
for r,e in enumerate(enc):
    ids[r,:len(e.ids)]=e.ids;m[r,:len(e.ids)]=1
feeds={}
for i in s.get_inputs():
    feeds[i.name]={"input_ids":ids,"attention_mask":m,"token_type_ids":np.zeros_like(ids)}[i.name]
o=s.run(None,feeds)
names=[x.name for x in s.get_outputs()];print(names,[x.shape for x in o],"tokens",[len(e.ids) for e in enc],file=sys.stderr)
out=names.index("sentence_embedding") if "sentence_embedding" in names else (names.index("last_hidden_state") if "last_hidden_state" in names else 0)
a=o[out]
if a.ndim==3:
    mm=m[:,:,None].astype(np.float32);a=(a*mm).sum(1)/np.maximum(mm.sum(1),1e-9)
a=a/np.linalg.norm(a,axis=1,keepdims=True)
json.dump({"model":"haive-specialist_08_association_linker-onnx-epoch8 (onnxruntime %s, tokenizers.Tokenizer, mean-pool over mask, L2)"%ort.__version__,"texts":texts,"vectors":[[round(float(x),7) for x in v] for v in a]},open(sys.argv[2],"w"))
