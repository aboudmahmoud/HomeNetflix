package app.nexus.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.common.error.ProblemWriterTestAccess;
import app.nexus.system.SettingsService;

class AdminNetworkFilterTests {

    private final SettingsService settings = mock(SettingsService.class);
    private final AdminNetworkFilter filter =
            new AdminNetworkFilter(settings, ProblemWriterTestAccess.create(JsonMapper.builder().build()));

    @Test
    void rejectsAdminRequestsFromLanByDefault() throws Exception {
        when(settings.get(AdminNetworkFilter.SETTING_KEY, Boolean.class)).thenReturn(Optional.empty());
        MockHttpServletResponse response = run("/api/v1/admin/libraries", "192.168.1.20");

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("ADMIN_LOCALHOST_ONLY");
    }

    @Test
    void allowsAdminRequestsFromLoopback() throws Exception {
        when(settings.get(AdminNetworkFilter.SETTING_KEY, Boolean.class)).thenReturn(Optional.empty());

        assertThat(run("/api/v1/admin/libraries", "127.0.0.1").getStatus()).isEqualTo(200);
        assertThat(run("/api/v1/admin/libraries", "0:0:0:0:0:0:0:1").getStatus()).isEqualTo(200);
    }

    @Test
    void allowsLanAdminWhenSettingDisabled() throws Exception {
        when(settings.get(AdminNetworkFilter.SETTING_KEY, Boolean.class)).thenReturn(Optional.of(false));

        assertThat(run("/api/v1/admin/libraries", "192.168.1.20").getStatus()).isEqualTo(200);
    }

    @Test
    void ignoresNonAdminPaths() throws Exception {
        assertThat(run("/api/v1/home", "192.168.1.20").getStatus()).isEqualTo(200);
        assertThat(run("/api/v1/administrator", "192.168.1.20").getStatus()).isEqualTo(200);
    }

    private MockHttpServletResponse run(String uri, String remoteAddr) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRemoteAddr(remoteAddr);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
