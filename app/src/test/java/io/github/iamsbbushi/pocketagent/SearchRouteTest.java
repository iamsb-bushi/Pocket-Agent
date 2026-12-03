package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import static org.junit.Assert.*;
public class SearchRouteTest {
    @Test public void modelAndSearchRoutesAreIndependent() {
        assertTrue(ModelConnectProxy.routeThroughSocks("api.deepseek.com",true,false));
        assertTrue(ModelConnectProxy.routeThroughSocks("API.DEEPSEEK.COM",true,false));
        assertFalse(ModelConnectProxy.routeThroughSocks("mcp.exa.ai",true,false));
        assertFalse(ModelConnectProxy.routeThroughSocks("search.parallel.ai",true,false));
        assertFalse(ModelConnectProxy.routeThroughSocks("opencode.ai.evil.example",true,false));
        assertFalse(ModelConnectProxy.routeThroughSocks("api.deepseek.com",false,true));
        assertTrue(ModelConnectProxy.routeThroughSocks("mcp.exa.ai",false,true));
    }
}
