// El cable, dentro del Android emulado: se conecta a la panda de fuera y se la da al USB. Si se cae, lo reintenta.
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <arpa/inet.h>
#include <sys/socket.h>
#include <netinet/tcp.h>
#include <fcntl.h>
static int usado(void){char b[4096]={0};int f=open("/sys/devices/platform/vhci_hcd.0/status",O_RDONLY);if(f<0)return -1;read(f,b,4095);close(f);char*l=strchr(b,'\n');if(!l)return -1;int st=0;sscanf(l+1,"%*s %*s %d",&st);return st!=4;}
static int todo(int s,char*b,int n){int k=0;while(k<n){int r=read(s,b+k,n-k);if(r<=0)return -1;k+=r;}return 0;}
int main(int c,char**v){for(;;usleep(200000)){if(usado())continue;int s=socket(AF_INET,SOCK_STREAM,0);struct sockaddr_in a={.sin_family=AF_INET,.sin_port=htons(atoi(v[1]))};inet_pton(AF_INET,"10.0.2.2",&a.sin_addr);
 if(connect(s,(void*)&a,sizeof a)){close(s);continue;}int u=1;setsockopt(s,IPPROTO_TCP,TCP_NODELAY,&u,4);char q[40]={1,0x11,(char)0x80,3};strcpy(q+8,"1-1");write(s,q,40);char h[8],d[312];
 if(todo(s,h,8)||h[7]||todo(s,d,312)){close(s);continue;}char t[64];int n=sprintf(t,"0 %d %d 2",s,1<<16|2);int f=open("/sys/devices/platform/vhci_hcd.0/attach",O_WRONLY);if(write(f,t,n)<0)perror("attach");else puts("enchufada");fflush(stdout);close(f);close(s);usleep(500000);}}
