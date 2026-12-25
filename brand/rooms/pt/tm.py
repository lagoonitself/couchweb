import numpy as np
from PIL import Image
def aces(x): return np.clip(x*(2.51*x+.03)/(x*(2.43*x+.59)+.14),0,1)
def show(x,ex=1): return Image.fromarray((aces(np.maximum(x*ex,0))**(1/2.2)*255+.5).astype(np.uint8))
