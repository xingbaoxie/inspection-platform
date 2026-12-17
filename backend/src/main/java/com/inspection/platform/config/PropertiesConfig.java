package com.inspection.platform.config;

import com.inspection.platform.model.ModelProperties;
import com.inspection.platform.robot.RobotProperties;
import com.inspection.platform.route.RouteDeploymentProperties;
import com.inspection.platform.sms.SmsProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
  JwtProperties.class,
  CorsProperties.class,
  ModelProperties.class,
  RobotProperties.class,
  RouteDeploymentProperties.class,
  SmsProperties.class
})
public class PropertiesConfig {}
