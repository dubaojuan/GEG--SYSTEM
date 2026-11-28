import pefile, os, ctypes

p = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                 ".venv", "Lib", "site-packages", "torch", "lib", "torch_python.dll")
print("file:", p, "exists:", os.path.exists(p))
pe = pefile.PE(p)
libs = sorted(set(e.dll.decode() for e in pe.DIRECTORY_ENTRY_IMPORT))
print("torch_python.dll 依赖的 DLL:")
for lib in libs:
    print("  ", lib)
