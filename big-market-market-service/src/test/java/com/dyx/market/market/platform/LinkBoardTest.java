package com.dyx.market.market.platform;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

public class LinkBoardTest {
    @Test public void generatedBoardsHaveEvenPairsAndAlwaysHaveACompleteLegalSolution() {
        for(int run=0;run<100;run++) {
            int[] board=LinkBoard.create();assertEquals(36,board.length);
            for(int tile=1;tile<=9;tile++) {
                int count=0;for(int value:board)if(value==tile)count++;
                assertTrue(count>0);assertEquals(0,count%2);
            }
            for(int pair=0;pair<18;pair++) {
                assertTrue(LinkBoard.legal(board,pair*2,pair*2+1));board[pair*2]=board[pair*2+1]=0;
            }
            assertTrue(Arrays.stream(board).allMatch(value->value==0));
        }
    }
    @Test public void exteriorRouteIsAllowedButThreeTurnsAreNot() {
        int[] board=new int[36];Arrays.fill(board,9);board[0]=board[5]=1;
        assertTrue(LinkBoard.legal(board,0,5));
        board[5]=9;board[35]=1;assertFalse(LinkBoard.legal(board,0,35));
    }
    @Test public void removedUnequalAndInvalidCoordinatesNeverScore() {
        int[] board=LinkBoard.create();board[0]=0;board[1]=1;board[2]=2;
        assertFalse(LinkBoard.legal(board,0,1));assertFalse(LinkBoard.legal(board,1,2));
        assertFalse(LinkBoard.legal(board,1,1));assertFalse(LinkBoard.legal(board,-1,1));assertFalse(LinkBoard.legal(board,1,36));
        assertFalse(LinkBoard.legal(null,0,1));assertFalse(LinkBoard.legal(new int[35],0,1));
    }
}
