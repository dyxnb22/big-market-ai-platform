package com.dyx.market.market.platform;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;

/** Six by six board. Empty outer border is part of the legal path, with at most two turns. */
public final class LinkBoard {
    private LinkBoard(){}
    public static int[] create(){
        int[] board=new int[36],pairs=new int[18];for(int i=0;i<18;i++)pairs[i]=i%9+1;
        SecureRandom random=new SecureRandom();for(int i=17;i>0;i--){int j=random.nextInt(i+1),v=pairs[i];pairs[i]=pairs[j];pairs[j]=v;}
        // Every initial pair is adjacent, so the board always has a complete legal solution.
        for(int i=0;i<18;i++){board[i*2]=pairs[i];board[i*2+1]=pairs[i];}return board;
    }
    public static boolean legal(int[] board,int a,int b){
        if(board==null||board.length!=36||a<0||b<0||a>=36||b>=36||a==b||board[a]==0||board[a]!=board[b])return false;
        int ar=a/6+1,ac=a%6+1,br=b/6+1,bc=b%6+1;int[][][] visited=new int[8][8][4];
        for(var row:visited)for(var cell:row)Arrays.fill(cell,3);
        int[] dr={-1,0,1,0},dc={0,1,0,-1};ArrayDeque<int[]> queue=new ArrayDeque<>();
        for(int direction=0;direction<4;direction++){queue.add(new int[]{ar,ac,direction,0});visited[ar][ac][direction]=0;}
        while(!queue.isEmpty()){
            int[] at=queue.remove();for(int direction=0;direction<4;direction++){
                int turns=at[3]+(direction==at[2]?0:1),r=at[0]+dr[direction],c=at[1]+dc[direction];
                if(turns>2||r<0||r>=8||c<0||c>=8)continue;
                if(r==br&&c==bc)return true;
                if(r>=1&&r<=6&&c>=1&&c<=6&&board[(r-1)*6+c-1]!=0)continue;
                if(visited[r][c][direction]<=turns)continue;visited[r][c][direction]=turns;queue.add(new int[]{r,c,direction,turns});
            }
        }return false;
    }
}
