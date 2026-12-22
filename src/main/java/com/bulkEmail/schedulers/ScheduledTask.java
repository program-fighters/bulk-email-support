package com.bulkEmail.schedulers;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ScheduledTask {
    @Autowired
    private RecoveryScheduler recoveryScheduler;

    @Scheduled(fixedDelayString = "${app.recovery.interval-ms}", initialDelayString = "${app.recovery.interval-ms}")
    public void recoverySchedulerRun() {
        log.debug("Inside recoverySchedulerRun():: Running recovery scheduler");
        recoveryScheduler.run();
    }
}
