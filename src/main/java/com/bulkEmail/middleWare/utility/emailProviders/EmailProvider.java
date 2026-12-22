package com.bulkEmail.middleWare.utility.emailProviders;

import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;

public interface EmailProvider {
    String name();

    SendResult send(EmailMessage message) throws EmailSendException;
}
