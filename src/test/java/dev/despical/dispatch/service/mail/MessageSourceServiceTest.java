/*
 * Dispatch - A private webmail application.
 * Copyright (C) 2026 Berke Akçen
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package dev.despical.dispatch.service.mail;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import dev.despical.dispatch.entity.mail.MailAccount;
import dev.despical.dispatch.entity.mail.MailFolder;
import dev.despical.dispatch.entity.mail.MailMessage;
import dev.despical.dispatch.exception.ApiException;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * @author Despical
 * <p>
 * Created at 08.12.2026
 */
class MessageSourceServiceTest {

    private final MailAccessService access = mock(MailAccessService.class);
    private final MailConnectionFactory connections = mock(MailConnectionFactory.class);
    private final Folder folder = mock(Folder.class, withSettings().extraInterfaces(UIDFolder.class));
    private final MessageSourceService service = new MessageSourceService(access, connections);
    private final MailMessage local = new MailMessage();

    @BeforeEach
    void setUp() throws Exception {
        MailAccount account = new MailAccount();
        MailFolder inbox = new MailFolder();
        inbox.setFullName("INBOX");
        local.setAccount(account);
        local.setFolder(inbox);
        local.setUidValidity(5);
        local.setImapUid(9);
        local.setInternetMessageId("<a@example.test>");
        Store store = mock(Store.class);
        when(access.message(1L, 2L, MailAccessService.Action.VIEW)).thenReturn(local);
        when(connections.openImap(account)).thenReturn(store);
        when(store.getFolder("INBOX")).thenReturn(folder);
        when(((UIDFolder) folder).getUIDValidity()).thenReturn(5L);
        when(folder.search(any())).thenReturn(new Message[0]);
    }

    @Test
    void returnsTheUntouchedSourceAndFallsBackToTheMessageId() throws Exception {
        Message remote = mock(Message.class);
        doAnswer(call -> {
            call.<OutputStream>getArgument(0).write("Received: x".getBytes(StandardCharsets.US_ASCII));
            return null;
        }).when(remote).writeTo(any());
        when(folder.search(any())).thenReturn(new Message[]{remote});

        assertThat(service.source(1L, 2L)).asString().isEqualTo("Received: x");
        verify(folder).open(Folder.READ_ONLY);
    }

    @Test
    void reportsAMessageThatIsGoneFromTheServer() {
        assertThatThrownBy(() -> service.source(1L, 2L))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("no longer exists");
    }
}
