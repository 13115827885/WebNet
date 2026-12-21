using System;
using System.Diagnostics;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Threading;

namespace WebNet {
    internal sealed class Flyout {
        readonly Canvas layer;
        readonly Button trigger;
        readonly Border primary,child;
        readonly Button[] parents=new Button[3],actions=new Button[3];
        readonly Action<int,int> select;
        readonly DispatcherTimer pending=new DispatcherTimer();
        readonly Stopwatch clock=new Stopwatch();
        readonly string[,] commands={{"通过 IP 连接","输入数字 ID","打开 RustDesk"},{"浏览远程文件","共享本机目录","复制目标 IP"},{"打开 Tailscale","下载 Twig","使用指南"}};
        Point apex,last;
        int active=-1,candidate=-1;
        bool right;
        static Brush Brush(string color){return (Brush)new BrushConverter().ConvertFromString(color);}
        static Border Panel() {
            return new Border{CornerRadius=new CornerRadius(8),Background=Brush("#FFFFFF"),BorderThickness=new Thickness(1),
                BorderBrush=Brush("#D6DCE3"),Padding=new Thickness(4),Width=185,
                Effect=new DropShadowEffect{Opacity=0.18,BlurRadius=16,ShadowDepth=3,Color=Colors.Black},Child=new StackPanel()};
        }
        static Button Row(Border panel,string text) {
            var row=new Button{Height=39,Content=text,Background=Brush("#FFFFFF"),Foreground=Brush("#1D2227"),Padding=new Thickness(10,4,10,4)};
            ((StackPanel)panel.Child).Children.Add(row);return row;
        }
        public Flyout(Window window,Canvas layer,Button trigger,Action<int,int> select) {
            this.layer=layer;this.trigger=trigger;this.select=select;
            primary=Panel();child=Panel();
            layer.Children.Add(primary);layer.Children.Add(child);
            for(int i=0;i<3;i++) {
                int index=i;
                parents[i]=Row(primary,"");
                var item=new DockPanel{Width=143};
                var arrow=new TextBlock{Text="‹",FontSize=19,VerticalAlignment=VerticalAlignment.Center,Foreground=Brush("#505962"),Margin=new Thickness(0,0,12,2)};
                item.Children.Add(arrow);item.Children.Add(new TextBlock{Text=new[]{"远程桌面","文件访问","应用与帮助"}[i],VerticalAlignment=VerticalAlignment.Center});
                parents[i].Content=item;
                parents[i].Click+=(s,e)=>Expand(index,Mouse.GetPosition(layer));
                parents[i].MouseMove+=(s,e)=>Hover(index,e.GetPosition(layer));
                actions[i]=Row(child,"");
                actions[i].MouseEnter+=(s,e)=>{Cancel();actions[index].Background=Brush("#ECF3FC");};
                actions[i].MouseLeave+=(s,e)=>actions[index].Background=Brush("#FFFFFF");
                actions[i].Click+=(s,e)=>{int group=active;Hide();select(group,index);};
            }
            pending.Tick+=(s,e)=>{
                int i=candidate;Cancel();
                if(i>=0 && parents[i].IsMouseOver)Expand(i,Mouse.GetPosition(layer));
            };
            child.MouseEnter+=(s,e)=>Cancel();
            primary.MouseLeave+=(s,e)=>Cancel();
            layer.MouseDown+=(s,e)=>{if(e.OriginalSource==layer){Hide();e.Handled=true;}};
            trigger.Click+=(s,e)=>Show();
            window.Deactivated+=(s,e)=>Hide();
            window.SizeChanged+=(s,e)=>Hide();
            window.PreviewKeyDown+=(s,e)=>{
                if(!layer.IsVisible)return;
                var key=e.Key;
                if(key==Key.Escape){Hide();e.Handled=true;return;}
                int parent=Array.FindIndex(parents,b=>b.IsKeyboardFocused),action=Array.FindIndex(actions,b=>b.IsKeyboardFocused);
                if(key==Key.Up || key==Key.Down) {
                    int step=key==Key.Up?2:1;
                    if(action>=0)actions[(action+step)%3].Focus();
                    else {int i=(Math.Max(parent,0)+step)%3;parents[i].Focus();Expand(i,Mouse.GetPosition(layer));}
                } else if(key==Key.Left || key==Key.Right) {
                    if(action>=0)parents[active].Focus();
                    else {Expand(Math.Max(0,parent),Mouse.GetPosition(layer));actions[0].Focus();}
                } else if(key==Key.Tab) {Hide();return;} else return;
                e.Handled=true;
            };
        }
        void Show() {
            layer.Visibility=Visibility.Visible;child.Visibility=Visibility.Collapsed;
            layer.UpdateLayout();
            Point p=trigger.TranslatePoint(new Point(trigger.ActualWidth,trigger.ActualHeight+5),layer);
            Canvas.SetLeft(primary,Math.Max(5,p.X-primary.Width));
            Canvas.SetTop(primary,p.Y);
            right=Canvas.GetLeft(primary)<child.Width+10;
            for(int i=0;i<3;i++) {
                parents[i].Background=Brush("#FFFFFF");
                ((TextBlock)((DockPanel)parents[i].Content).Children[0]).Text=right?"›":"‹";
            }
            parents[0].Focus();
        }
        void Cancel(){pending.Stop();candidate=-1;}
        void Hide(){
            if(layer.Visibility!=Visibility.Visible)return;
            layer.Visibility=Visibility.Collapsed;active=-1;Cancel();trigger.Focus();
        }
        void Expand(int i,Point p) {
            Cancel();active=i;apex=last=p;clock.Restart();
            for(int j=0;j<3;j++) {
                parents[j].Background=Brush(i==j?"#E8F2FF":"#FFFFFF");
                actions[j].Content=commands[i,j];
            }
            child.Visibility=Visibility.Visible;
            Canvas.SetLeft(child,Canvas.GetLeft(primary)+(right?primary.Width+3:-child.Width-3));
            Canvas.SetTop(child,Canvas.GetTop(primary)+39*i);
        }
        void Hover(int i,Point p) {
            if(i==active){Cancel();apex=last=p;clock.Restart();return;}
            double edge=Canvas.GetLeft(child)+(right?0:child.Width),top=Canvas.GetTop(child);
            if(active>=0 && MenuAim.Protect(apex.X,apex.Y,p.X,p.Y,last.X,edge,top,top+child.ActualHeight,clock.ElapsedMilliseconds)) {
                candidate=i;
                if(!pending.IsEnabled){pending.Interval=TimeSpan.FromMilliseconds(Math.Max(1,330-clock.ElapsedMilliseconds));pending.Start();}
                last=p;return;
            }
            Expand(i,p);
        }
    }
}
