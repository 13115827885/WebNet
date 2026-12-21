using System;

namespace WebNet {
    internal static class MenuAim {
        // The apex is the last stable position over the active row. The base is
        // the near edge of the expanded menu. Mirror the X axis for left flyouts.
        public static bool Protect(double ax,double ay,double x,double y,double lastX,
                                   double edge,double top,double bottom,double age) {
            if(age<0 || age>=330 || bottom<=top)return false;
            double dx=edge-ax;
            if(Math.Abs(dx)<2 || (x-lastX)*Math.Sign(dx)<-1)return false;
            double t=(x-ax)/dx;
            if(t<=0 || t>1)return false;
            return y>=ay+(top-10-ay)*t && y<=ay+(bottom+10-ay)*t;
        }
    }
}
