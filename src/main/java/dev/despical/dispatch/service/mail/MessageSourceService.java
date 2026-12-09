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

import dev.despical.dispatch.entity.mail.MailMessage;
import dev.despical.dispatch.exception.ApiException;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.MessageIDTerm;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;

/**
 * Reads the untouched MIME source of a received message from its mail server. Dispatch only stores
 * the parsed parts, so headers and routing details exist nowhere else.
 *
 * @author Despical
 * <p>
 * Created at 08.12.2026
 */
@Service
@RequiredArgsConstructor
public class MessageSourceService {

    private final MailAccessService access;
    private final MailConnectionFactory connections;

    @Transactional(readOnly = true)
    public byte[] source(Long actorId, Long messageId) {
        MailMessage local = access.message(actorId, messageId, MailAccessService.Action.VIEW);
        if (local.getFolder() == null) throw missing();

        try (Store store = connections.openImap(local.getAccount())) {
            Folder folder = store.getFolder(local.getFolder().getFullName());
            folder.open(Folder.READ_ONLY);
            try {
                Message remote = find(folder, local);
                if (remote == null) throw missing();
                ByteArrayOutputStream source = new ByteArrayOutputStream();
                remote.writeTo(source);
                return source.toByteArray();
            } finally {
                folder.close(false);
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                "The original message could not be read from the mail server.");
        }
    }

    private Message find(Folder folder, MailMessage local) throws MessagingException {
        if (folder instanceof UIDFolder uids && uids.getUIDValidity() == local.getUidValidity()) {
            Message message = uids.getMessageByUID(local.getImapUid());
            if (message != null) return message;
        }
        if (local.getInternetMessageId() == null) return null;
        Message[] matches = folder.search(new MessageIDTerm(local.getInternetMessageId()));
        return matches.length == 0 ? null : matches[0];
    }

    private ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "The message no longer exists on the server.");
    }
}
